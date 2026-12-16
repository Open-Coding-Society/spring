package com.open.spring.mvc.calls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.method.HandlerTypePredicate;

import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.jokes.JokesApiController;

/**
 * Which controllers CallExceptionHandler answers for: everything under com.open.spring.mvc.calls (so a
 * feature's new controller needs no edit), nothing elsewhere; and the Retry-After a refusal carries.
 */
class CallExceptionHandlerScopeTest {

    private static HandlerTypePredicate scope() {
        ControllerAdvice advice = AnnotatedElementUtils.findMergedAnnotation(CallExceptionHandler.class, ControllerAdvice.class);
        return HandlerTypePredicate.builder()
                .basePackage(advice.basePackages())
                .basePackageClass(advice.basePackageClasses())
                .assignableType(advice.assignableTypes())
                .annotation(advice.annotations())
                .build();
    }

    @Test
    void itAnswersForEveryControllerUnderTheCallsPackagesAndNoOther() {
        assertTrue(scope().test(CallApiRestController.class));
        assertTrue(scope().test(CallMeshRestController.class));
        assertTrue(scope().test(CallRoles.class), "a class in a calls subpackage, as calls.pairing's controllers are");
        assertFalse(scope().test(JokesApiController.class));
    }

    @Test
    void aLimitsRefusalSaysHowLongToWaitAndEvery503SaysToTryAgain() {
        CallTestStore store = new CallTestStore();
        CallExceptionHandler handler = store.exceptionHandler();

        ResponseEntity<Map<String, String>> slow = handler.refused(new CallException(HttpStatus.TOO_MANY_REQUESTS, "SLOW_DOWN", 1));
        ResponseEntity<Map<String, String>> down = handler.refused(new CallException(HttpStatus.SERVICE_UNAVAILABLE, "MEDIA_UNAVAILABLE"));
        ResponseEntity<Map<String, String>> refused = handler.refused(new CallException(HttpStatus.FORBIDDEN, "NOT_IN_CALL"));

        assertEquals("1", slow.getHeaders().getFirst(HttpHeaders.RETRY_AFTER));
        assertEquals(Map.of("reason", "SLOW_DOWN"), slow.getBody());
        assertEquals("30", down.getHeaders().getFirst(HttpHeaders.RETRY_AFTER));
        assertFalse(refused.getHeaders().containsKey(HttpHeaders.RETRY_AFTER));
    }
}
