package com.open.spring.mvc.calls.agenda;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.person.Person;

import jakarta.servlet.http.HttpServletRequest;

/**
 * A board call's agenda (CallAgendaService), member routes:
 * <ul>
 * <li>GET /api/calls/{id}/agenda - {sections, index, endsAt, running} for anyone allowed in the room;</li>
 * <li>POST /api/calls/{id}/agenda/start {sections: [{key, minutes}]}, .../next and .../stop - the same, for the
 * team and the moderators while they are in the call.</li>
 * </ul>
 * Refusals: 409 NOT_A_BOARD_CALL or AGENDA_NOT_RUNNING, 403 NOT_IN_CALL, NOT_ON_THE_TEAM or NOT_A_MEMBER,
 * 400 BAD_AGENDA, 404 CALL_NOT_FOUND.
 */
@RestController
@RequestMapping("/api/calls")
public class CallAgendaApiRestController {

    /** The sections Start runs, in order. */
    public record StartRequest(List<SectionBody> sections) {}

    /** One section as the page sends it. */
    public record SectionBody(String key, Integer minutes) {}

    private final CallApiRestController calls;
    private final CallAgendaService agendas;

    public CallAgendaApiRestController(CallApiRestController calls, CallAgendaService agendas) {
        this.calls = calls;
        this.agendas = agendas;
    }

    @GetMapping("/{id:\\d+}/agenda")
    public ResponseEntity<Map<String, Object>> read(@PathVariable long id, Authentication authentication,
            HttpServletRequest request) {
        return ResponseEntity.ok(agendas.read(calls.signedIn(authentication, request), id));
    }

    @PostMapping("/{id:\\d+}/agenda/start")
    public ResponseEntity<Map<String, Object>> start(@PathVariable long id,
            @RequestBody(required = false) StartRequest body, Authentication authentication, HttpServletRequest request) {
        Person person = calls.signedIn(authentication, request);
        return ResponseEntity.ok(agendas.start(person, id, sections(body)));
    }

    @PostMapping("/{id:\\d+}/agenda/next")
    public ResponseEntity<Map<String, Object>> next(@PathVariable long id, Authentication authentication,
            HttpServletRequest request) {
        return ResponseEntity.ok(agendas.next(calls.signedIn(authentication, request), id));
    }

    @PostMapping("/{id:\\d+}/agenda/stop")
    public ResponseEntity<Map<String, Object>> stop(@PathVariable long id, Authentication authentication,
            HttpServletRequest request) {
        return ResponseEntity.ok(agendas.stop(calls.signedIn(authentication, request), id));
    }

    // The body's sections, or a 400 when there are none or one has no minutes.
    private static List<CallAgendaService.Section> sections(StartRequest body) {
        if (body == null || body.sections() == null) {
            throw new CallException(HttpStatus.BAD_REQUEST, CallAgendaService.BAD_AGENDA);
        }
        return body.sections().stream().map(section -> {
            if (section == null || section.minutes() == null) {
                throw new CallException(HttpStatus.BAD_REQUEST, CallAgendaService.BAD_AGENDA);
            }
            return new CallAgendaService.Section(section.key(), section.minutes());
        }).toList();
    }
}
