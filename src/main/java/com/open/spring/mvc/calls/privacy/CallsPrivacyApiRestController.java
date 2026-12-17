package com.open.spring.mvc.calls.privacy;

import java.time.Duration;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;

import jakarta.servlet.http.HttpServletRequest;

/**
 * GET /api/calls/privacy: the district data sheet (docs/data-inventory.yml) for Pages' /calls/privacy/, open to
 * anyone, signed in or not, like the public settings. It is the file as written and the same for everyone: no
 * counts and nothing about anyone. It comes only from the OCS pages and answers 404 calls_disabled while calls
 * are off.
 */
@RestController
@RequestMapping("/api/calls/privacy")
public class CallsPrivacyApiRestController {

    // The sheet changes only with a new build, so a browser may keep it a while.
    private static final CacheControl KEEP = CacheControl.maxAge(Duration.ofMinutes(10));

    private final CallApiRestController calls;
    private final DataInventorySource sheet;

    public CallsPrivacyApiRestController(CallApiRestController calls, DataInventorySource sheet) {
        this.calls = calls;
        this.sheet = sheet;
    }

    @GetMapping
    public ResponseEntity<DataInventory> sheet(HttpServletRequest request) {
        calls.fromPages(request);
        return ResponseEntity.ok().cacheControl(KEEP).body(sheet.current());
    }
}
