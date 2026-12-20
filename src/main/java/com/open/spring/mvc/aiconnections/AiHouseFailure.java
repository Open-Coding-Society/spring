package com.open.spring.mvc.aiconnections;

import java.util.Locale;

/**
 * A house model failure Spring acts on, read from the HTTP status and, for 400, 401, 403, 404, 429
 * and 500, from words in the error body. OCS Intelligence runs a LiteLLM gateway, which answers 429
 * both when a key has too many requests and when no copy of a model is running, 400 for a model name
 * it doesn't offer, 408 when it stopped waiting for a model, and 500 both for its own errors and when
 * it can't connect to a model; only the body tells them apart. These words are LiteLLM's (and
 * Ollama's) error texts, not a contract, so a changed text falls back to an ordinary provider
 * failure: the next model is tried, and the server is never taken out of service by mistake. The body
 * is only searched, never logged or returned.
 */
final class AiHouseFailure extends AiProviderFailure {

    /** What went wrong. A kind with a trouble counts toward taking the whole server out of service. */
    enum Kind {
        /** The connection was refused or timed out: no model can be reached. */
        UNREACHABLE(AiHouseHealth.Trouble.UNREACHABLE),
        /** 502 or 503, or the gateway has no copy of this model running (429) or can't connect to it (500). */
        UNAVAILABLE(AiHouseHealth.Trouble.UNREACHABLE),
        /** The gateway stopped waiting for the model (LiteLLM's 408, or 504). */
        GATEWAY_TIMEOUT(AiHouseHealth.Trouble.NOT_RESPONDING),
        /** Our own request timeout, or a waiting user's time limit, passed. */
        TIMED_OUT(AiHouseHealth.Trouble.NOT_RESPONDING),
        /** The server offers no models to this key: it listed none, or refused every one it listed. */
        NO_MODELS(AiHouseHealth.Trouble.NO_MODELS),
        /** A rate or parallel-request limit (any other 429): the model works but is busy. */
        BUSY(null),
        /** The server doesn't offer this model to this key (400 or 404 naming the model, or 401/403 model access). */
        NOT_LISTED(null),
        /** The key was refused (any other 401 or 403); every model would refuse it too. */
        KEY_REFUSED(null);

        private final AiHouseHealth.Trouble trouble;

        Kind(AiHouseHealth.Trouble trouble) {
            this.trouble = trouble;
        }

        /** The trouble this kind shows when every model fails with it, or null when it doesn't show the server down. */
        AiHouseHealth.Trouble trouble() {
            return trouble;
        }
    }

    private final Kind kind;

    private AiHouseFailure(Kind kind, String message, int httpStatus) {
        super(true, message, httpStatus);
        this.kind = kind;
    }

    Kind kind() {
        return kind;
    }

    /** Counts toward taking the server out of service when every model fails this way. */
    boolean showsServerDown() {
        return kind.trouble() != null;
    }

    /** The house failure an HTTP error shows, or null when it is an ordinary provider failure. */
    static AiHouseFailure fromStatus(int status, String body) {
        String text = body == null ? "" : body.toLowerCase(Locale.ROOT);
        return switch (status) {
            case 502, 503 -> new AiHouseFailure(Kind.UNAVAILABLE,
                    "The house model is unavailable (HTTP " + status + ").", status);
            case 500 -> text.contains("apiconnectionerror")
                    ? new AiHouseFailure(Kind.UNAVAILABLE, "The house model server can't reach this model (HTTP 500).", status)
                    : null;
            case 408, 504 -> new AiHouseFailure(Kind.GATEWAY_TIMEOUT,
                    "The house model server stopped waiting for the model (HTTP " + status + ").", status);
            case 429 -> text.contains("no deployments available") || text.contains("no healthy deployments")
                    ? new AiHouseFailure(Kind.UNAVAILABLE, "No copy of the house model is running (HTTP 429).", status)
                    : new AiHouseFailure(Kind.BUSY, "The house model is busy (HTTP 429).", status);
            // Ollama's 404 reads 'model "x" not found'; a plain wrong-URL 404 page doesn't name a model.
            case 400, 404 -> text.contains("invalid model name") || text.contains("model not found")
                    || text.contains("model_not_found")
                    || status == 404 && text.contains("model") && text.contains("not found")
                    ? notListed(status) : null;
            case 401, 403 -> text.contains("not allowed to access model") || text.contains("model_access_denied")
                    ? notListed(status)
                    : new AiHouseFailure(Kind.KEY_REFUSED,
                            "The house model server refused the API key (HTTP " + status + ").", status);
            default -> null;
        };
    }

    static AiHouseFailure unreachable() {
        return new AiHouseFailure(Kind.UNREACHABLE, "The house model server could not be reached.", 0);
    }

    static AiHouseFailure timedOut() {
        return new AiHouseFailure(Kind.TIMED_OUT, "The house model timed out.", 0);
    }

    /** A waiting user's time limit passed before the model could be asked (again). */
    static AiHouseFailure outOfTime() {
        return new AiHouseFailure(Kind.TIMED_OUT, "The house model exceeded its interactive time limit.", 0);
    }

    static AiHouseFailure noModels() {
        return new AiHouseFailure(Kind.NO_MODELS, "The house model server offers no models to this key.", 0);
    }

    /** Every model failed in a way that shows the server down, so the whole server is treated that way. */
    static AiHouseFailure everyModel(AiHouseHealth.Trouble trouble) {
        return switch (trouble) {
            case NOT_RESPONDING -> new AiHouseFailure(Kind.TIMED_OUT, "No house model answered in time.", 0);
            case UNREACHABLE -> new AiHouseFailure(Kind.UNAVAILABLE, "No house model is available.", 0);
            case NO_MODELS -> noModels();
        };
    }

    private static AiHouseFailure notListed(int status) {
        return new AiHouseFailure(Kind.NOT_LISTED,
                "The house model server does not offer this model to this key (HTTP " + status + ").", status);
    }
}
