package com.open.spring.mvc.calls.watch;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.kit.CallPassGuard;

/** A laptop's watch pass works only in its own room, and only while the rules that gave it still hold. */
@Component
public class CallLapPassGuard implements CallPassGuard {

    private final CallWatchService watch;

    public CallLapPassGuard(CallWatchService watch) {
        this.watch = watch;
    }

    @Override
    public boolean admits(String identity, String roomName) {
        return watch.admits(identity, roomName);
    }
}
