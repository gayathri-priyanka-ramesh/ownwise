package ownwise;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * Validates the model's proposed action against the words actually spoken.
 * The local model is small; when the transcript clearly signals a different request
 * (a question versus a statement, a completed service versus a lookup) the transcript wins.
 * Unsupported or unsafe requests never become a write draft.
 */
final class VoiceIntent {
    enum Approval { APPROVE, REJECT, NONE }

    private static final Pattern QUESTION = Pattern.compile(
            "^(?:(?:so|and|ok|okay|hey|please|tell me|can you tell me|could you tell me)\\s+)*(?:when|what|whats|which|where|how|is|are|was|were|does|do|did|has|have|had|will|would|can|could|should|till when|until when|whens)\\b");
    private static final Pattern WARRANTY = cue("warrant\\w*|guarantee\\w*|covered|coverage|expir\\w*");
    private static final Pattern SERVICE = cue("servic\\w*|maintenance|maintained|repair\\w*|tune ?up|overhaul\\w*|due");
    private static final Pattern SERVICE_DONE = cue(
            "serviced|servicing (?:was |is |got |has been )?(?:done|completed|finished)|service (?:was |is |got |has been )?(?:done|completed|finished)"
            + "|repaired|got (?:\\w+ ){0,3}fixed|was fixed|maintenance (?:was |is )?done|did (?:the |a )?(?:service|servicing)"
            + "|record(?:ed)? (?:a |the |another )?(?:service|servicing|maintenance)|log (?:a |the )?service|had (?:it |the \\w+ )?serviced");
    private static final Pattern SERVICE_LAST = cue("last|previous|previously|recent|latest|when was|when did");
    private static final Pattern SERVICE_NEXT = cue("next|due|upcoming|when should|when do i|when will|when is");
    private static final Pattern WARRANTY_SET = cue(
            "set|update|change|save|record|add|enter|expires|expiring|ends|ending|valid|till|until|upto|up to|extend\\w*|lasts?|is for|for \\d+|is \\d+|of \\d+");
    private static final Pattern DELETE = cue("delete|remove|erase|discard|get rid of|throw away|trash|sold|scrap");
    private static final Pattern EDIT = cue(
            "rename|edit|(?:change|update|edit|modify|correct|fix|set) (?:the |its |my |his |her )?(?:\\w+ ){0,3}?(?:name|nickname|colou?r|brand|model|location|place|serial number|serial|price|purchase source)");
    private static final Pattern FIND = cue(
            "show|list|find|search|look up|lookup|which (?:\\w+ )*(?:do|have|did) i|what (?:\\w+ )*(?:do i have|have i got|i have|i own|do i own|is there|are there)|do i (?:have|own)|how many|what is in|whats in");
    private static final Pattern ADD = cue(
            "add|adding|bought|buy|purchased|purchase|got (?:a |an |my |the |one )?(?:new )?\\w+|new|register|vaang\\w*|vang\\w*|vaangi\\w*|include|save (?:a |an |my )?new");

    // Closed-class reply words (English, Hindi and Tamil approvals common in Indian English speech).
    private static final Set<String> APPROVE_WORDS = Set.of("yes", "yeah", "yep", "yup", "ya", "yea", "ok", "okay", "okey",
            "sure", "correct", "right", "fine", "confirm", "confirmed", "save", "proceed", "ahead", "haan", "han", "ha", "haa",
            "aama", "aamaa", "aam", "aamam", "sari", "seri", "theek", "thik", "done", "perfect", "good", "great", "exactly",
            "absolutely", "alright", "affirmative");
    private static final Set<String> FILLER_WORDS = Set.of("go", "it", "that", "thats", "this", "is", "the", "and", "please",
            "now", "do", "all", "looks", "look", "sounds", "ji", "pannunga", "pannu", "panni", "pannidu", "seiyunga", "karo",
            "kar", "so", "then", "just", "very", "much", "thank", "thanks", "you", "nice", "cool", "sir", "madam", "its",
            "same", "one", "with", "details", "record", "store", "keep", "add", "as", "well", "hai", "da", "ma");
    private static final Set<String> NEGATIVE_WORDS = Set.of("no", "nope", "not", "dont", "never", "wait", "cancel",
            "stop", "change", "wrong", "illa", "venda", "vendam", "nahi", "nahin", "mat", "hold", "instead", "but", "actually",
            "incorrect", "unsure", "maybe", "later");

    private VoiceIntent() {}

    private static Pattern cue(String alternatives) {
        return Pattern.compile("(?<![\\p{L}\\p{N}])(?:" + alternatives + ")(?![\\p{L}\\p{N}])");
    }

    static boolean isQuestion(String raw) {
        return raw.contains("?") || QUESTION.matcher(SpokenText.normalize(raw)).find();
    }

    /** Classifies a short reply to a pending draft without asking the model. */
    static Approval approval(String raw) {
        String text = SpokenText.normalize(raw);
        if (text.isEmpty() || text.split(" ").length > 8 || text.matches(".*\\d.*")) return Approval.NONE;
        if (text.matches(".*\\b(?:not sure|unsure|maybe|dont know|do not know|no idea|not certain)\\b.*")) return Approval.NONE;
        String[] words = text.split(" ");
        for (String word : words) {
            if (NEGATIVE_WORDS.contains(word)) {
                // A bare refusal rejects the draft; "no, it was serviced today" is a correction for the model.
                boolean bare = java.util.Arrays.stream(words).allMatch(w -> NEGATIVE_WORDS.contains(w)
                        || FILLER_WORDS.contains(w) || Set.of("save", "need", "want", "thanks", "not").contains(w));
                return bare ? Approval.REJECT : Approval.NONE;
            }
        }
        boolean approving = false;
        for (String word : words) {
            if (APPROVE_WORDS.contains(word)) approving = true;
            else if (!FILLER_WORDS.contains(word)) return Approval.NONE;
        }
        return approving ? Approval.APPROVE : Approval.NONE;
    }

    /** Returns the action the transcript supports, or "clarify" when a write is not justified. */
    static String action(String raw, String proposed, boolean hasDate) {
        String text = SpokenText.normalize(raw);
        boolean question = isQuestion(raw);
        boolean warranty = WARRANTY.matcher(text).find();
        boolean service = SERVICE_DONE.matcher(text).find()
                || SERVICE.matcher(text.replaceAll("\\bdue\\b", "")).find() || (text.matches(".*\\bdue\\b.*") && !warranty);
        if (DELETE.matcher(text).find() && !warranty && !service) return "delete_asset";
        if (EDIT.matcher(text).find() && !warranty && !service) return "edit_asset";
        if (warranty && !service) {
            if (question) return "query_warranty";
            return hasDate || WARRANTY_SET.matcher(text).find() ? "set_warranty" : "query_warranty";
        }
        if (service && !warranty) {
            if (SERVICE_DONE.matcher(text).find() && !question) return "record_service";
            // "It was service today, next one due in three months": a dated statement about completed work.
            if (!question && hasDate && text.matches(".*\\b(?:was|got|had|did|done|completed|finished)\\b.*")) return "record_service";
            if (question || SERVICE_NEXT.matcher(text).find()) return "query_service";
            if (hasDate) return "record_service";
            return Set.of("record_service", "query_service").contains(proposed) ? proposed : "query_service";
        }
        if (warranty) return Set.of("set_warranty", "query_warranty", "record_service", "query_service").contains(proposed)
                ? proposed : "clarify";
        if (FIND.matcher(text).find() && !ADD.matcher(text).find()) return "find_assets";
        if (ADD.matcher(text).find()) return "add_asset";
        if ("find_assets".equals(proposed) && question) return "find_assets";
        return "clarify";
    }

    /** A statement naming a catalog product with no other request, e.g. a garbled "… Dell laptop vaanginen". */
    static boolean productStatement(String raw) {
        String text = SpokenText.normalize(raw);
        return !isQuestion(raw) && !WARRANTY.matcher(text).find() && !SERVICE.matcher(text).find()
                && !FIND.matcher(text).find() && !DELETE.matcher(text).find() && !EDIT.matcher(text).find();
    }

    static String serviceQuestion(String raw, String proposed) {
        String text = SpokenText.normalize(raw);
        boolean last = SERVICE_LAST.matcher(text).find();
        boolean next = SERVICE_NEXT.matcher(text).find();
        if (last && !next) return "last";
        if (next && !last) return "next";
        if (last) return "both";
        return proposed == null || proposed.isBlank() ? "both" : proposed;
    }
}
