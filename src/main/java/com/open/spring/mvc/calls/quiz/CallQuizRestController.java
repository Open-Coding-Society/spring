package com.open.spring.mvc.calls.quiz;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;
import com.open.spring.mvc.person.Person;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The TV quiz. Sets: GET/POST /api/calls/quiz-sets, PUT/DELETE /api/calls/quiz-sets/{id}, POST
 * /api/calls/quiz-sets/{id}/approve (staff). A run in a class's call: POST /api/calls/{id}/quiz/{start, next,
 * reveal, end} (moderators), GET /api/calls/{id}/quiz (ETag; 304 when nothing changed) and POST
 * /api/calls/{id}/quiz/answer for phones in the class. Paper cards: PUT/GET /api/calls/quiz/cards (staff) and
 * POST /api/calls/{id}/quiz/card-answers (moderators). Every route is signed in from an OCS page.
 */
@RestController
public class CallQuizRestController {

    private final CallApiRestController calls;
    private final CallQuizSets sets;
    private final CallQuizService runs;
    private final CallQuizCards cards;

    public CallQuizRestController(CallApiRestController calls, CallQuizSets sets, CallQuizService runs,
            CallQuizCards cards) {
        this.calls = calls;
        this.sets = sets;
        this.runs = runs;
        this.cards = cards;
    }

    // ---- sets ----

    @GetMapping("/api/calls/quiz-sets")
    public List<CallQuizSets.SetView> sets(@RequestParam(required = false) String course, Authentication authentication,
            HttpServletRequest request) {
        return sets.list(calls.signedIn(authentication, request), course);
    }

    @PostMapping("/api/calls/quiz-sets")
    public CallQuizSets.SetView create(@RequestBody CallQuizSets.SetRequest body, Authentication authentication,
            HttpServletRequest request) {
        return sets.create(calls.signedIn(authentication, request), body);
    }

    @PutMapping("/api/calls/quiz-sets/{id:\\d+}")
    public CallQuizSets.SetView update(@PathVariable long id, @RequestBody CallQuizSets.SetRequest body,
            Authentication authentication, HttpServletRequest request) {
        return sets.update(calls.signedIn(authentication, request), id, body);
    }

    @DeleteMapping("/api/calls/quiz-sets/{id:\\d+}")
    public ResponseEntity<Void> delete(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        sets.delete(calls.signedIn(authentication, request), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/calls/quiz-sets/{id:\\d+}/approve")
    public CallQuizSets.SetView approve(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        return sets.approve(calls.signedIn(authentication, request), id);
    }

    // ---- a run ----

    @PostMapping("/api/calls/{id:\\d+}/quiz/start")
    public Map<String, Object> start(@PathVariable long id, @RequestBody(required = false) CallQuizService.StartRequest body,
            Authentication authentication, HttpServletRequest request) {
        return runs.start(calls.signedIn(authentication, request), id, body);
    }

    @PostMapping("/api/calls/{id:\\d+}/quiz/next")
    public Map<String, Object> next(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        return runs.next(calls.signedIn(authentication, request), id);
    }

    @PostMapping("/api/calls/{id:\\d+}/quiz/reveal")
    public Map<String, Object> reveal(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        return runs.reveal(calls.signedIn(authentication, request), id);
    }

    @PostMapping("/api/calls/{id:\\d+}/quiz/end")
    public Map<String, Object> end(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        return runs.end(calls.signedIn(authentication, request), id);
    }

    /** A phone's view; If-None-Match with the last ETag answers 304 when nothing changed. */
    @GetMapping("/api/calls/{id:\\d+}/quiz")
    public ResponseEntity<Map<String, Object>> view(@PathVariable long id,
            @RequestHeader(value = HttpHeaders.IF_NONE_MATCH, required = false) String ifNoneMatch,
            Authentication authentication, HttpServletRequest request) {
        Person person = calls.signedIn(authentication, request);
        CallQuizService.PhoneView view = runs.view(person, id);
        if (view.etag().equals(ifNoneMatch)) {
            return ResponseEntity.status(HttpStatus.NOT_MODIFIED).eTag(view.etag()).build();
        }
        return ResponseEntity.ok().eTag(view.etag()).header(HttpHeaders.CACHE_CONTROL, "no-cache").body(view.body());
    }

    @PostMapping("/api/calls/{id:\\d+}/quiz/answer")
    public CallQuizService.Answered answer(@PathVariable long id, @RequestBody CallQuizService.AnswerRequest body,
            Authentication authentication, HttpServletRequest request) {
        return runs.answer(calls.signedIn(authentication, request), id, body);
    }

    // ---- paper cards ----

    @PutMapping("/api/calls/quiz/cards")
    public CallQuizCards.Cards assign(@RequestBody CallQuizCards.CardsRequest body, Authentication authentication,
            HttpServletRequest request) {
        return cards.assign(calls.signedIn(authentication, request), body);
    }

    @GetMapping("/api/calls/quiz/cards")
    public CallQuizCards.Cards cards(@RequestParam(required = false) String course, Authentication authentication,
            HttpServletRequest request) {
        return cards.list(calls.signedIn(authentication, request), course);
    }

    @PostMapping("/api/calls/{id:\\d+}/quiz/card-answers")
    public CallQuizService.CardsRead cardAnswers(@PathVariable long id,
            @RequestBody CallQuizService.CardAnswersRequest body, Authentication authentication,
            HttpServletRequest request) {
        return runs.cardAnswers(calls.signedIn(authentication, request), id, body);
    }
}
