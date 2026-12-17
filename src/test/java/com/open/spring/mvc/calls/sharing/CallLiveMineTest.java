package com.open.spring.mvc.calls.sharing;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

import com.open.spring.mvc.calls.video.InCallTestCall;

/** GET /api/calls/live/mine: the live calls I am in right now, for Share to my call on a lesson's runner. */
class CallLiveMineTest {

    @Test
    void listsOnlyTheCallsThisPersonIsInNow() throws Exception {
        InCallTestCall call = InCallTestCall.galene();
        call.serve(new CallLiveMineRestController(call.calls(), new CallLiveMine(call.store.rooms, call.store.tokens,
                call.store.presence, call.store.properties)));
        call.joins(call.ada);

        call.get("/api/calls/live/mine", call.ada).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(call.id()))
                .andExpect(jsonPath("$[0].title").value("Binary Beasts"))
                .andExpect(jsonPath("$[0].media").value("galene"));
        call.get("/api/calls/live/mine", call.niko).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        call.get("/api/calls/live/mine", call.stranger).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    }
}
