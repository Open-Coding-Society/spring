package com.open.spring.mvc.calls.agenda;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

/**
 * The limits of a board call's agenda (calls.agenda.* in application.properties): how many sections one
 * may have, and the most minutes one section may run. The page's sections (the agenda panel's entry, Pages'
 * data/call_panels/agenda.yml) stay inside them; Spring refuses anything else with 400 BAD_AGENDA.
 */
@Component
@ConfigurationProperties(prefix = "calls.agenda")
@Validated
@Data
public class CallAgendaProperties {

    /** The most sections one agenda may have. */
    @Min(1)
    @Max(20)
    private int maxSections = 8;

    /** The most minutes one section may run. */
    @Min(1)
    @Max(120)
    private int maxMinutes = 30;
}
