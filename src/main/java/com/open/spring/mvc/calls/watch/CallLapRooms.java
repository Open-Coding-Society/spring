package com.open.spring.mvc.calls.watch;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.lifecycle.CallEnded;

/**
 * Which rooms' lap screens a teacher opened. Kept in memory: a restart closes every lap screen, the
 * safe side, and a call that ends closes its own.
 */
@Component
public class CallLapRooms {

    private final Set<String> open = ConcurrentHashMap.newKeySet();

    public void open(String roomName) {
        open.add(roomName);
    }

    public void close(String roomName) {
        open.remove(roomName);
    }

    public boolean isOpen(String roomName) {
        return open.contains(roomName);
    }

    @EventListener
    public void ended(CallEnded ended) {
        close(ended.room().getRoomName());
    }
}
