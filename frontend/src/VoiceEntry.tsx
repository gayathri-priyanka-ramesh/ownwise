import { useEffect, useRef, useState } from 'react';
import { api, displayDate } from './api';
import type { Asset, Fields, ServiceProposal, WarrantyProposal } from './api';

type Phase = 'idle' | 'requesting' | 'recording' | 'transcribing' | 'interpreting';
type Result =
  | { type: 'confirmation'; requestId: string }
  | { type: 'draft'; action: 'add_asset'; fields: { name: string; category: string | null }; duplicates: Asset[]; productFields?: Record<string, string> }
  | WarrantyProposal
  | ServiceProposal
  | { type: 'asset_results'; text: string; items: Asset[] }
  | { type: 'answer'; assetId: string; text: string }
  | { type: 'edit'; assetId: string; assetName: string }
  | { type: 'clarification'; question: string; candidates: Asset[] };

const formats = ['audio/webm;codecs=opus', 'audio/mp4', 'audio/ogg;codecs=opus'];

// "Samsung · kitchen" does not say what the asset is; lead with the product when the display name omits it.
function assetLabel(asset: Asset) {
  const display = asset.displayName ?? asset.name;
  const product = (asset as Asset & { product?: string }).product ?? asset.name;
  return display.toLowerCase().includes(product.toLowerCase()) ? display : `${product} · ${display}`;
}
const maxBytes = 5 * 1024 * 1024;

function recordingError(error: unknown) {
  if (error instanceof DOMException && error.name === 'NotAllowedError') {
    return 'Microphone permission was denied. Allow it in your browser settings or add manually.';
  }
  return 'The microphone could not start. Check your device or add manually.';
}

export function VoiceEntry({ state, locked, selectedAssetId, pendingRequestId, warrantyAwaitingDate, onOpenAsset, onEdit, formAnswer, onAnswer, onConfirm, onDraft, onWarranty, onService, onChange, onChoicesChange, micRef }: {
  state?: string;
  locked: boolean;
  selectedAssetId?: string;
  pendingRequestId?: string;
  warrantyAwaitingDate?: string;
  onOpenAsset: (id: string) => void;
  /** Opens an asset with its edit form. */
  onEdit: (id: string) => void;
  /** Sends words to whichever product form is open right now; undefined while none is. */
  formAnswer: (text: string) => Promise<string> | undefined;
  onAnswer?: (text: string, correction: boolean) => Promise<string> | undefined;
  onConfirm: (requestId: string) => Promise<string | undefined>;
  onDraft: (fields: Fields, duplicates: Asset[], profile?: Record<string, string>) => string;
  onWarranty: (draft: WarrantyProposal) => void;
  onService: (draft: ServiceProposal) => void;
  onChange: () => void;
  onChoicesChange: (open: boolean) => void;
  micRef?: { current: HTMLButtonElement | null };
}) {
  const [phase, setPhase] = useState<Phase>('idle');
  const [text, setText] = useState('');
  const [message, setMessage] = useState('');
  const [results, setResults] = useState<Asset[]>([]);
  const [candidates, setCandidates] = useState<Asset[]>([]);
  const [answer, setAnswer] = useState('');
  const [editing, setEditing] = useState(false);
  const [speaking, setSpeaking] = useState(false);
  const [edited, setEdited] = useState('');
  const recentAsset = useRef<string | undefined>(undefined);
  const chosenAsset = useRef<string | undefined>(undefined);
  const active = useRef<AbortController | undefined>(undefined);
  const recorder = useRef<MediaRecorder | undefined>(undefined);
  const timer = useRef<number | undefined>(undefined);

  useEffect(() => {
    recentAsset.current = undefined;
    chosenAsset.current = undefined;
  }, [selectedAssetId]);

  useEffect(() => () => {
    active.current?.abort();
    window.speechSynthesis?.cancel();
    window.clearTimeout(timer.current);
    const current = recorder.current;
    if (current && current.state !== 'inactive') current.stop();
    current?.stream.getTracks().forEach(track => track.stop());
  }, []);

  useEffect(() => { onChoicesChange(candidates.length > 0); }, [candidates.length, onChoicesChange]);

  function reset() {
    active.current?.abort();
    window.clearTimeout(timer.current);
    const current = recorder.current;
    if (current && current.state !== 'inactive') {
      current.stop();
      current.stream.getTracks().forEach(track => track.stop());
    }
    chosenAsset.current = undefined;
    setText('');
    clearResult();
    setPhase('idle');
    onChange();
  }

  async function startRecording() {
    if (phase !== 'idle' || state !== 'ready' || locked) return;
    chosenAsset.current = undefined;
    const controller = new AbortController();
    active.current = controller;
    clearResult();
    setText('');
    setPhase('requesting');
    let stream: MediaStream | undefined;
    try {
      stream = await navigator.mediaDevices.getUserMedia({ audio: true });
      if (controller.signal.aborted) {
        stream.getTracks().forEach(track => track.stop());
        return;
      }
      const format = formats.find(type => MediaRecorder.isTypeSupported(type));
      if (!format) {
        throw new Error('Unsupported recording format');
      }
      const current = new MediaRecorder(stream, { mimeType: format });
      recorder.current = current;
      let size = 0;
      let invalid = false;
      const chunks: Blob[] = [];
      current.ondataavailable = event => {
        size += event.data.size;
        if (size > maxBytes) {
          invalid = true;
          if (current.state !== 'inactive') current.stop();
          return;
        }
        if (event.data.size) chunks.push(event.data);
      };
      current.onerror = () => {
        invalid = true;
        if (current.state !== 'inactive') current.stop();
      };
      current.onstop = () => {
        current.stream.getTracks().forEach(track => track.stop());
        if (recorder.current === current) {
          window.clearTimeout(timer.current);
          recorder.current = undefined;
        }
        if (controller.signal.aborted) return;
        if (invalid || size === 0) {
          setMessage('The recording was empty, interrupted, or larger than 5 MiB. Try again.');
          setPhase('idle');
          return;
        }
        void transcribe(new Blob(chunks, { type: current.mimeType || format }), controller);
      };
      current.start(250);
      timer.current = window.setTimeout(() => {
        if (current.state === 'recording') current.stop();
      }, 29500);
      setPhase('recording');
    } catch (error) {
      stream?.getTracks().forEach(track => track.stop());
      if (!controller.signal.aborted) {
        setMessage(recordingError(error));
        setPhase('idle');
      }
    }
  }

  async function transcribe(clip: Blob, controller: AbortController) {
    setPhase('transcribing');
    try {
      const body = new FormData();
      body.append('audio', clip, 'clip');
      const result = await api<{ text: string }>('/transcriptions', { method: 'POST', body }, controller.signal);
      if (controller.signal.aborted) return;
      const detailResponse = onAnswer?.(result.text, false);
      if (detailResponse) {
        setText(result.text);
        const prompt = await detailResponse;
        if (prompt) { setMessage(prompt); play(prompt); }
        return;
      }
      setText(result.text);
      await interpret(result.text, undefined, controller);
    } catch (error) {
      if (!controller.signal.aborted) setMessage((error as Error).message);
    } finally {
      if (!controller.signal.aborted) setPhase('idle');
    }
  }

  function clearResult() {
    window.speechSynthesis?.cancel();
    setMessage('');
    setCandidates([]);
    setResults([]);
    setAnswer('');
  }

  // Applies a typed correction to what was heard, as if it had been spoken that way.
  async function applyEdit() {
    const corrected = edited.trim();
    setEditing(false);
    if (!corrected || corrected === text.trim() || phase !== 'idle' || locked) return;
    setText(corrected);
    const detailResponse = onAnswer?.(corrected, true);
    if (!detailResponse) { void interpret(corrected, undefined, undefined, ''); return; }
    clearResult();
    setPhase('interpreting');
    try {
      const prompt = await detailResponse;
      if (prompt) { setMessage(prompt); play(prompt); }
    } catch (error) {
      setMessage((error as Error).message);
    } finally {
      setPhase('idle');
    }
  }

  // Replies are always shown as text; they are also spoken when the browser allows it.
  function play(text: string) {
    if (!window.speechSynthesis || !window.SpeechSynthesisUtterance) return;
    window.speechSynthesis.cancel();
    const utterance = new SpeechSynthesisUtterance(text);
    utterance.onstart = () => setSpeaking(true);
    utterance.onend = utterance.onerror = () => { if (!window.speechSynthesis.speaking) setSpeaking(false); };
    utterance.lang = 'en-IN';
    const english = window.speechSynthesis.getVoices().filter(voice => /^en(?:-|$)/i.test(voice.lang));
    const voice = english.find(voice => voice.lang.toLowerCase() === 'en-in') ?? english[0];
    if (voice) {
      utterance.voice = voice;
      utterance.lang = voice.lang;
    }
    window.speechSynthesis.speak(utterance);
  }

  async function interpret(transcript: string, choice?: string, recording?: AbortController, previous?: string) {
    if (!transcript.trim() || locked || (!recording && phase !== 'idle')) return;
    clearResult();
    setPhase('interpreting');
    const controller = recording ?? new AbortController();
    active.current = controller;
    if (choice) chosenAsset.current = choice;
    // A reply to "What date should I use?" may be any spoken date: "31 March", "in two years", "next December".
    const dateWords = /\b(?:\d|today|tomorrow|next|this|end of|(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*|(?:a|an|one|two|three|four|five|six|seven|eight|nine|ten|twelve|eighteen|twenty|\d+) (?:days?|weeks?|months?|years?))\b/i;
    const replyingWithDate = warrantyAwaitingDate && dateWords.test(transcript) && !/\b(?:servic|warrant|add|show|find|delete|remove)/i.test(transcript);
    // The server uses the open or most recent asset only when the transcript names no other asset.
    const contextAsset = replyingWithDate ? warrantyAwaitingDate : chosenAsset.current ?? recentAsset.current ?? selectedAssetId;
    try {
      const result = await api<Result>('/interpretations', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ text: replyingWithDate ? `Save it as ${transcript}` : transcript, selectedAssetId: contextAsset,
          pendingRequestId, previousRequest: previous ?? (transcript === text ? '' : text),
          timeZone: Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC' }),
      }, controller.signal);
      if (controller.signal.aborted) return;
      if (result.type !== 'confirmation') onChange();
      if (result.type === 'confirmation') {
        const response = await onConfirm(result.requestId);
        if (response) { setAnswer(response); play(response); }
        return;
      } else if (result.type === 'clarification') {
        setMessage(result.question);
        const choices = result.candidates ?? [];
        setCandidates(choices);
        play(choices.length ? result.question + ' ' + choices.map(assetLabel).join(', ') + '.' : result.question);
        return;
      }
      if (result.type === 'asset_results') {
        setResults(result.items);
        setAnswer(result.text);
        play(result.text);
      } else if (result.type === 'answer') {
        recentAsset.current = result.assetId;
        setAnswer(result.text);
        play(result.text);
      } else if (result.type === 'edit') {
        // Editing works like adding: the form opens and reads the change from what was just said.
        recentAsset.current = result.assetId;
        onEdit(result.assetId);
        let reply: string | undefined;
        for (let attempt = 0; attempt < 40 && !controller.signal.aborted && reply === undefined; attempt++) {
          await new Promise(resolve => window.setTimeout(resolve, 150));
          const pending = formAnswer(transcript);
          if (pending) reply = await pending;
        }
        if (controller.signal.aborted) return;
        const prompt = !reply || reply.startsWith('I could not identify')
          ? `Editing ${result.assetName}. Tell me what to change, for example “change the colour to black”, then say save.` : reply;
        setMessage(prompt);
        play(prompt);
      } else if (result.action === 'set_warranty') {
        recentAsset.current = result.assetId;
        onWarranty(result);
        const expiry = result.fields.expiresOn;
        // A misheard year ("2021" for "2029") would silently propose an expired warranty, so say it out loud.
        const past = expiry && expiry < new Date().toLocaleDateString('en-CA');
        play(past ? `${displayDate(expiry)} is already in the past. Say the correct date, or say yes to save it anyway.`
          : expiry ? `Set the warranty expiry for ${result.assetName} to ${displayDate(expiry)}? Say yes to save.`
          : `What date should I use for ${result.assetName}’s warranty?`);
      } else if (result.action === 'record_service') {
        recentAsset.current = result.assetId;
        onService(result);
        const { completedOn, nextOn } = result.fields;
        const next = nextOn ? ` Next service on ${displayDate(nextOn)}.` : '';
        play(completedOn && !result.nextUnclear
          ? `Record service for ${result.assetName} on ${displayDate(completedOn)}?${next} Say yes to save.`
          : result.summary ?? 'Review the service dates.');
      } else {
        const prompt = onDraft({ name: result.fields.name, category: result.fields.category ?? '' }, result.duplicates, result.productFields);
        setMessage(prompt);
        play(prompt);
      }
    } catch (error) {
      if (!controller.signal.aborted) setMessage((error as Error).message);
    } finally {
      if (!controller.signal.aborted) setPhase('idle');
    }
  }

  const canRecord = typeof navigator.mediaDevices?.getUserMedia === 'function' && typeof MediaRecorder !== 'undefined';
  const statuses = {
    requesting: 'Waiting for microphone permission…',
    recording: 'Recording. Say an asset, warranty or service request.',
    transcribing: 'Transcribing…',
    interpreting: 'Interpreting your request…',
  };
  const status = phase !== 'idle' ? statuses[phase] :
    state === 'loading' ? 'Voice is warming up. Manual entry is ready.' :
    state === 'ready' ? (canRecord ? (pendingRequestId ? 'Say yes to save the draft, or say a correction.' : 'Say an asset, warranty or service request.') : 'Voice needs a supported browser on HTTPS or localhost.') :
    state === 'unavailable' ? 'Voice is unavailable. You can add and find assets manually.' : 'Checking voice availability…';

  const reply = message || answer;
  return <section className="voice-entry" aria-label="Voice entry">
    <div className="voice">
      <button className="mic" type="button" ref={micRef} aria-label={phase === 'recording' ? 'Stop recording' : 'Start recording'}
        disabled={locked || (phase !== 'recording' && (phase !== 'idle' || state !== 'ready' || !canRecord))}
        onClick={() => phase === 'recording' ? recorder.current?.stop() : void startRecording()}>
        {phase === 'recording' ? <span aria-hidden="true">■</span> :
          <svg viewBox="0 0 24 24" width="24" height="24" fill="none" stroke="currentColor" strokeWidth="2" aria-hidden="true">
            <rect x="9" y="3" width="6" height="12" rx="3"/><path d="M5 11v1a7 7 0 0 0 14 0v-1M12 19v3"/>
          </svg>}<span>{phase === 'recording' ? 'Stop' : 'Tap to speak'}</span>
      </button>
      <div className="voice-text">
        {editing ? <form className="voice-edit" onSubmit={event => { event.preventDefault(); void applyEdit(); }}>
          <input aria-label="Edit transcript" autoFocus maxLength={800} value={edited} onChange={event => setEdited(event.target.value)}
            onKeyDown={event => { if (event.key === 'Escape') { event.stopPropagation(); event.nativeEvent.stopImmediatePropagation(); setEditing(false); } }} />
          <button className="icon-button" aria-label="Apply transcript correction" title="Apply">✓</button>
          <button className="icon-button" type="button" aria-label="Cancel transcript edit" title="Cancel" onClick={() => setEditing(false)}>×</button>
        </form> : text && <p className="heard"><span className="sr-only">You said: </span><span id="transcript">{text}</span>
          <button className="icon-button" type="button" aria-label="Edit transcript" title="Edit what was heard"
            disabled={locked || phase !== 'idle'} onClick={() => { setEdited(text); setEditing(true); }}>✎</button></p>}
        {phase === 'idle' && reply ? <div className="reply-row"><p className="reply" role="alert">{reply}</p>
          {/* The reply is spoken once; the speaker says it again if it was missed or the device stayed silent. */}
          {/* While it is speaking, the same spot holds a mute button that stops it. */}
          {window.speechSynthesis && <button className="icon-button" type="button" aria-label={speaking ? 'Mute reply' : 'Play reply again'}
            title={speaking ? 'Mute' : 'Play reply again'}
            onClick={() => { if (speaking) { window.speechSynthesis.cancel(); setSpeaking(false); } else play(reply); }}>
            <svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
              <path d="M11 5 6 9H3v6h3l5 4z"/>{speaking ? <path d="m16 9 6 6M22 9l-6 6"/> : <path d="M15.5 8.5a5 5 0 0 1 0 7M18.5 5.5a9 9 0 0 1 0 13"/>}</svg>
          </button>}</div> : <p className="voice-status" role="status">{status}</p>}
      </div>
      {(phase !== 'idle') &&
        <button className="secondary" aria-label="Cancel voice request" onClick={reset}>Cancel</button>}
    </div>
    <div className={'voice-feedback' + (candidates.length ? ' has-choices' : '')} hidden={!candidates.length && !results.length}>
    {candidates.length > 0 && <h2>Which asset do you mean?</h2>}
    {candidates.length > 0 && <ul className="assets" aria-label="Matching assets">
      {candidates.map(asset => <li key={asset.id}>
        <button className="asset" disabled={locked || phase !== 'idle'} onClick={() => void interpret(text, asset.id)}>
          <strong>{assetLabel(asset)}</strong><span>{asset.category ?? 'Uncategorized'} · {asset.id.slice(0, 8)}</span>
        </button>
      </li>)}
    </ul>}
    {results.length > 0 && <ul className="assets" aria-label="Voice search results">
      {results.map(asset => <li key={asset.id}><button className="asset" onClick={() => { setResults([]); onOpenAsset(asset.id); }}>
        <strong>{assetLabel(asset)}</strong><span>{asset.category ?? 'Uncategorized'}</span>
      </button></li>)}
    </ul>}
    </div>
  </section>;
}
