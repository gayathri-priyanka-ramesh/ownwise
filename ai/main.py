import asyncio
from contextlib import asynccontextmanager
from threading import Lock, Thread

import av
from fastapi import FastAPI, HTTPException, UploadFile
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from pydantic import BaseModel, Field

from models import FORMATS, MAX_BYTES, Models, decode_audio

models = Models()
inference_lock = Lock()


@asynccontextmanager
async def lifespan(_app):
    Thread(target=models.load, name="model-loader", daemon=True).start()
    yield


app = FastAPI(docs_url=None, redoc_url=None, openapi_url=None, lifespan=lifespan)


@app.exception_handler(RequestValidationError)
async def invalid_request(_request, _error):
    return JSONResponse(status_code=422, content={"detail": "Check the worker request format."})


@app.get("/health")
def health() -> dict[str, str]:
    return {"transcription": models.transcription, "interpretation": models.interpretation}


class Transcript(BaseModel):
    pendingConfirmation: bool = False
    previousRequest: str = Field(default="", max_length=800)
    text: str = Field(min_length=1, max_length=800)


async def infer(operation, *args):
    if models.transcription != "ready" or models.interpretation != "ready":
        raise HTTPException(503, "Voice models are unavailable or warming up.")
    if not inference_lock.acquire(blocking=False):
        raise HTTPException(429, "Voice is busy. Try again shortly.")

    def run():
        try:
            return operation(*args)
        finally:
            inference_lock.release()

    future = asyncio.get_running_loop().run_in_executor(None, run)
    try:
        return await asyncio.wait_for(asyncio.shield(future), timeout=45)
    except TimeoutError:
        future.add_done_callback(lambda task: task.exception())
        raise HTTPException(503, "Voice took too long. Try again or add manually.") from None
    except asyncio.CancelledError:
        future.add_done_callback(lambda task: task.exception())
        raise


def transcribe_clip(data: bytes, demuxer: str) -> str:
    try:
        samples = decode_audio(data, demuxer)
    except (ValueError, av.error.FFmpegError):
        raise HTTPException(422, "Use a clear recording of up to 30 seconds.") from None
    return models.transcribe(samples)


@app.post("/transcribe")
async def transcribe(audio: UploadFile):
    try:
        demuxer = FORMATS.get((audio.content_type or "").split(";", 1)[0].lower())
        if demuxer is None:
            raise HTTPException(415, "This recording format is unsupported.")
        data = await audio.read(MAX_BYTES + 1)
    finally:
        await audio.close()
    if len(data) > MAX_BYTES:
        raise HTTPException(413, "This recording is too large.")
    try:
        text = await infer(transcribe_clip, data, demuxer)
    except HTTPException:
        raise
    except Exception:
        raise HTTPException(503, "Transcription failed. Try again or add manually.") from None
    if not text:
        raise HTTPException(422, "No clear speech was heard. Try again or add manually.")
    return {"text": text}


@app.post("/interpret")
async def interpret(transcript: Transcript):
    try:
        return await infer(models.interpret, transcript.text, transcript.pendingConfirmation, transcript.previousRequest)
    except HTTPException:
        raise
    except ValueError:
        return {"action": "clarify", "name": "", "category": ""}
    except Exception:
        raise HTTPException(503, "Interpretation failed. Try again or add manually.") from None


class ProfileContext(BaseModel):
    text: str = Field(min_length=1, max_length=16000)


@app.post("/profile")
async def profile(transcript: ProfileContext):
    try:
        return await infer(models.profile, transcript.text)
    except HTTPException:
        raise
    except Exception:
        raise HTTPException(503, "Could not interpret those details. Edit the form or try again.") from None
