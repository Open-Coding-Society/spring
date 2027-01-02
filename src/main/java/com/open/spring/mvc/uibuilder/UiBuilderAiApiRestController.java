package com.open.spring.mvc.uibuilder;

import java.util.Locale;
import java.util.Map;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.open.spring.mvc.uibuilder.UiBuilderAiService.Answer;
import com.open.spring.mvc.uibuilder.UiBuilderAiService.Refusal;
import com.open.spring.mvc.uibuilder.UiBuilderAiService.Started;
import com.open.spring.mvc.uibuilder.UiBuilderAiService.Writers;
import com.open.spring.mvc.uibuilder.UiBuilderPageService.Caller;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Build with AI under /api/ui-builder/ai: GET says what can write a page for the caller. Under
 * /answers, POST starts an answer, GET says whether it is ready, DELETE stops it. The rules are in
 * UiBuilderAiService; an answer is its owner's alone, and anybody else gets 404.
 */
@RestController
@RequestMapping("/api/ui-builder/ai")
@PreAuthorize("isAuthenticated()")
public class UiBuilderAiApiRestController {

    /**
     * DTO for POST. kind is "page" or "check"; text is the student's notes, or the page to change or check.
     * groq is true when the editor told the student that Groq may write it; an older editor leaves it out.
     */
    public record AskRequest(String kind, String instructions, String text, Boolean groq) {}

    /** DTO for an answer: state is writing, ready (with answer) or failed (with reason). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AnswerView(String id, String state, String answer, String reason) {
        static AnswerView of(Answer answer) {
            return new AnswerView(answer.id(), lower(answer.state()), answer.answer(), lower(answer.reason()));
        }

        private static String lower(Enum<?> value) {
            return value == null ? null : value.name().toLowerCase(Locale.ROOT);
        }
    }

    private final UiBuilderAiService ai;
    private final UiBuilderPageService pages;
    private final UiBuilderRequestGuard guard;

    public UiBuilderAiApiRestController(UiBuilderAiService ai, UiBuilderPageService pages, UiBuilderRequestGuard guard) {
        this.ai = ai;
        this.pages = pages;
        this.guard = guard;
    }

    @GetMapping
    public ResponseEntity<Writers> writers(Authentication authentication, HttpServletRequest request) {
        return respond(HttpStatus.OK, ai.writers(signedIn(authentication, request)));
    }

    @PostMapping("/answers")
    public ResponseEntity<AnswerView> ask(@RequestBody AskRequest body, Authentication authentication, HttpServletRequest request) {
        Caller caller = signedIn(authentication, request);
        Started started = ai.start(caller, body.kind(), body.instructions(), body.text(), Boolean.TRUE.equals(body.groq()));
        if (started.refusal() != null) {
            throw refused(started.refusal());
        }
        return respond(HttpStatus.ACCEPTED, AnswerView.of(started.answer()));
    }

    @GetMapping("/answers/{id}")
    public ResponseEntity<AnswerView> answer(@PathVariable String id, Authentication authentication, HttpServletRequest request) {
        Caller caller = signedIn(authentication, request);
        return respond(HttpStatus.OK, AnswerView.of(ai.find(caller, id).orElseThrow(UiBuilderAiApiRestController::notFound)));
    }

    @DeleteMapping("/answers/{id}")
    public ResponseEntity<Void> cancel(@PathVariable String id, Authentication authentication, HttpServletRequest request) {
        if (!ai.cancel(signedIn(authentication, request), id)) {
            throw notFound();
        }
        return respond(HttpStatus.NO_CONTENT, null);
    }

    private Caller signedIn(Authentication authentication, HttpServletRequest request) {
        guard.check(request);
        return pages.caller(authentication).orElseThrow(UiBuilderException::signInRequired);
    }

    private static <T> ResponseEntity<T> respond(HttpStatus status, T body) {
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
    }

    private static UiBuilderException notFound() {
        return new UiBuilderException(HttpStatus.NOT_FOUND, "not_found", Map.of());
    }

    private static UiBuilderException refused(Refusal refusal) {
        return switch (refusal) {
            case INVALID -> new UiBuilderException(HttpStatus.BAD_REQUEST, "invalid_ai_request", Map.of());
            case STILL_WRITING -> new UiBuilderException(HttpStatus.CONFLICT, "ai_still_writing", Map.of());
            case HOURLY_LIMIT -> new UiBuilderException(HttpStatus.TOO_MANY_REQUESTS, "ai_hourly_limit",
                    Map.of("perHour", UiBuilderAiService.PER_HOUR));
            case BUSY -> new UiBuilderException(HttpStatus.SERVICE_UNAVAILABLE, "ai_busy", Map.of());
        };
    }
}
