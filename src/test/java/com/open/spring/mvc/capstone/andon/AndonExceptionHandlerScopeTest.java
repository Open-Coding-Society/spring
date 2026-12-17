package com.open.spring.mvc.capstone.andon;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.method.HandlerTypePredicate;

import com.open.spring.mvc.calls.CallExceptionHandler;
import com.open.spring.mvc.capstone.handoff.TeamHandoffApiRestController;

/**
 * The team pulse and the handoff answer their refusals as /api/calls does ({"reason": ...}, 404 calls_disabled
 * while calls are off, 503 when the database fails), because CallExceptionHandler names their packages. The line
 * that adds AndonPackage and TeamHandoffPackage to its basePackageClasses is in the lane's handoff.
 */
class AndonExceptionHandlerScopeTest {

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
    void theCallsAdviceAnswersForTheAndonAndHandoffControllers() {
        assertTrue(scope().test(AndonApiRestController.class), "CallExceptionHandler's basePackageClasses lists AndonPackage");
        assertTrue(scope().test(TeamHandoffApiRestController.class), "and TeamHandoffPackage");
    }
}
