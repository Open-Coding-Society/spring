package com.open.spring.mvc.bathroom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * DELETE /api/bathroom/clear wipes every queue. It used to trust a role=ADMIN query parameter,
 * so any signed-in student could send it; now the account itself must be an admin.
 */
class BathroomClearAccessTest {

    private BathroomQueueJPARepository repository;
    private BathroomQueueApiController controller;

    private static UserDetails user(String uid, String... roles) {
        return User.withUsername(uid).password("x").authorities(roles).build();
    }

    @BeforeEach
    void setUp() {
        repository = mock(BathroomQueueJPARepository.class);
        controller = new BathroomQueueApiController();
        ReflectionTestUtils.setField(controller, "repository", repository);
    }

    @Test
    void aStudentSayingRoleAdminCannotClearTheQueues() {
        assertEquals(HttpStatus.UNAUTHORIZED,
                controller.clearTable("ADMIN", user("lex", "ROLE_USER", "ROLE_STUDENT")).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, controller.clearTable("ADMIN", null).getStatusCode());
        verify(repository, never()).deleteAllRowsInBulk();
    }

    @Test
    void anAdminClearsTheQueues() {
        assertEquals(HttpStatus.OK, controller.clearTable(null, user("toby", "ROLE_ADMIN")).getStatusCode());
        verify(repository).deleteAllRowsInBulk();
    }
}
