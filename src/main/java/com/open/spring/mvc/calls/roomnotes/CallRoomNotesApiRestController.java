package com.open.spring.mvc.calls.roomnotes;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The room TV's notes: the in-call routes under /api/calls/{id}/notes and the saved records under
 * /api/calls/room-notes. Member routes; CallRoomNotesService checks who may on each request.
 */
@RestController
public class CallRoomNotesApiRestController {

    private final CallApiRestController calls;
    private final CallRoomNotesService notes;

    public CallRoomNotesApiRestController(CallApiRestController calls, CallRoomNotesService notes) {
        this.calls = calls;
        this.notes = notes;
    }

    /** POST /api/calls/{id}/notes/start: 200 {running: true, ok}; a moderator in the call. */
    @PostMapping("/api/calls/{id:\\d+}/notes/start")
    public CallRoomNotesService.View start(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        return notes.start(calls.signedIn(authentication, request), id);
    }

    /** POST /api/calls/{id}/notes/stop: 200 {running: false}; nothing is saved. */
    @PostMapping("/api/calls/{id:\\d+}/notes/stop")
    public CallRoomNotesService.View stop(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        return notes.stop(calls.signedIn(authentication, request), id);
    }

    /** POST /api/calls/{id}/notes/ok: the presenter OKs their screen being in the notes. */
    @PostMapping("/api/calls/{id:\\d+}/notes/ok")
    public CallRoomNotesService.View ok(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        return notes.ok(calls.signedIn(authentication, request), id);
    }

    /** POST /api/calls/{id}/notes/withdraw: the presenter's screen stays out of these notes. */
    @PostMapping("/api/calls/{id:\\d+}/notes/withdraw")
    public CallRoomNotesService.View withdraw(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
        return notes.withdraw(calls.signedIn(authentication, request), id);
    }

    /** POST /api/calls/{id}/notes/save {headings, stills}: 200 {recordId}; the notes end. */
    @PostMapping("/api/calls/{id:\\d+}/notes/save")
    public CallRoomNotesService.Saved save(@PathVariable long id, @RequestBody(required = false) CallRoomNotesService.SaveRequest body,
            Authentication authentication, HttpServletRequest request) {
        return notes.save(calls.signedIn(authentication, request), id, body);
    }

    /** GET /api/calls/room-notes/{recordId}: the record's title, date, still count and notes.md. */
    @GetMapping("/api/calls/room-notes/{recordId:\\d+}")
    public CallRoomNotesService.RecordView read(@PathVariable long recordId, Authentication authentication,
            HttpServletRequest request) {
        return notes.read(calls.signedIn(authentication, request), recordId);
    }

    /** GET /api/calls/room-notes/{recordId}/stills/{n}: the image, never cached by a shared cache. */
    @GetMapping("/api/calls/room-notes/{recordId:\\d+}/stills/{position:\\d+}")
    public ResponseEntity<byte[]> still(@PathVariable long recordId, @PathVariable int position,
            Authentication authentication, HttpServletRequest request) {
        var still = notes.still(calls.signedIn(authentication, request), recordId, position);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore().cachePrivate())
                .contentType(MediaType.parseMediaType(still.mime()))
                .body(still.image());
    }

    /** DELETE /api/calls/room-notes/{recordId}: 204; the teacher who saved it, or an admin. */
    @DeleteMapping("/api/calls/room-notes/{recordId:\\d+}")
    public ResponseEntity<Void> delete(@PathVariable long recordId, Authentication authentication,
            HttpServletRequest request) {
        notes.delete(calls.signedIn(authentication, request), recordId);
        return ResponseEntity.noContent().build();
    }
}
