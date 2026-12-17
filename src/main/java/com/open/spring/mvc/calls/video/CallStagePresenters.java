package com.open.spring.mvc.calls.video;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.stage.CallStageService;

/** CallVideoPresenters from the stage's lineup: the identity in its current slot, when one is running. */
@Component
public class CallStagePresenters implements CallVideoPresenters {

    private final CallStageService stage;

    public CallStagePresenters(CallStageService stage) {
        this.stage = stage;
    }

    @Override
    public boolean isOnStage(String roomName, String identity) {
        return stage.state(roomName)
                .filter(view -> view.current() >= 0 && view.current() < view.lineup().size())
                .map(view -> identity.equals(view.lineup().get(view.current()).identity()))
                .orElse(false);
    }
}
