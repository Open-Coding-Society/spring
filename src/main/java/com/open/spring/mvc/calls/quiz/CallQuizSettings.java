package com.open.spring.mvc.calls.quiz;

import java.util.function.Supplier;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.open.spring.mvc.calls.kit.CallFeatureSetting;

/** The quiz numbers a call page reads from GET /api/calls/settings. */
@Configuration
public class CallQuizSettings {

    @Bean
    public CallFeatureSetting quizPollMs(CallQuizProperties quiz) {
        return setting("quiz.poll-ms", quiz::getPollMs);
    }

    @Bean
    public CallFeatureSetting quizMaxQuestions(CallQuizProperties quiz) {
        return setting("quiz.max-questions", quiz::getMaxQuestions);
    }

    @Bean
    public CallFeatureSetting quizMaxSeconds(CallQuizProperties quiz) {
        return setting("quiz.max-seconds", quiz::getMaxSeconds);
    }

    static CallFeatureSetting setting(String key, Supplier<Object> value) {
        return new CallFeatureSetting() {
            @Override
            public String key() {
                return key;
            }

            @Override
            public Object value() {
                return value.get();
            }
        };
    }
}
