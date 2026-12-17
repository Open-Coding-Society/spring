package com.open.spring.mvc.calls.agenda;

import java.util.Optional;

import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.kit.CallRoomStateSection;

/**
 * The room envelope's "agenda": {sections: [{key, minutes}], index, endsAt, running}, while a board call
 * has one. Every page in the call and the TV read the timer from here, so they agree on the section and
 * when its time is up. No names: the agenda holds only keys and minutes.
 */
@Component
public class CallAgendaSection implements CallRoomStateSection {

    private final CallAgendaService agendas;

    public CallAgendaSection(CallAgendaService agendas) {
        this.agendas = agendas;
    }

    @Override
    public String name() {
        return "agenda";
    }

    @Override
    public Optional<Object> stateFor(CallRoomEntity room) {
        return agendas.agendaOf(room.getRoomName()).map(CallAgendaService.Agenda::view);
    }
}
