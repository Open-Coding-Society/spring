package com.open.spring.mvc.calls;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import com.open.spring.mvc.calls.events.CallEventWindowJpaRepository;
import com.open.spring.mvc.calls.kit.CallKit;
import com.open.spring.mvc.calls.guests.CallGuestCodeJpaRepository;
import com.open.spring.mvc.calls.guests.CallGuestInviteJpaRepository;
import com.open.spring.mvc.calls.pairing.CallDisplayClaimJpaRepository;
import com.open.spring.mvc.calls.quiz.CallQuizCardJpaRepository;
import com.open.spring.mvc.calls.quiz.CallQuizSetJpaRepository;
import com.open.spring.mvc.calls.pairing.CallDisplayClaimService;
import com.open.spring.mvc.calls.pairing.CallDisplayKeyRoute;
import com.open.spring.mvc.calls.pairing.CallDisplayPassGuard;
import com.open.spring.mvc.calls.security.CallKeyRoute;
import com.open.spring.mvc.directmessages.DirectMessageConversationJpaRepository;
import com.open.spring.mvc.directmessages.DirectMessageService;
import com.open.spring.mvc.groups.CourseGroupProperties;
import com.open.spring.mvc.groups.GroupChatRealtimeService;
import com.open.spring.mvc.groups.GroupsJpaRepository;
import com.open.spring.mvc.groups.MentorAccess;
import com.open.spring.mvc.person.PersonJpaRepository;

/**
 * Every calls bean, wired as Spring wires it, starts on the settings application.properties ships:
 * calls.media=mesh and no Galène address or key (a pairing service that asked for Galène's moderators
 * once stopped the whole app from booting there), and again with calls.media=galene. Everything the
 * calls packages use from the rest of the app is a stand-in; the calls beans are the real ones.
 */
class CallsBootTest {

    @Configuration
    @EnableConfigurationProperties
    @ComponentScan(basePackageClasses = CallsPackage.class, excludeFilters = {
            @ComponentScan.Filter(type = FilterType.REGEX, pattern = ".*Test(\\$.*)?"),
            @ComponentScan.Filter(type = FilterType.ANNOTATION, classes = TestConfiguration.class)})
    @Import(CourseGroupProperties.class)
    static class CallsAndStandIns {

        @Bean
        PersonJpaRepository personJpaRepository() {
            return mock(PersonJpaRepository.class);
        }

        @Bean
        GroupsJpaRepository groupsJpaRepository() {
            return mock(GroupsJpaRepository.class);
        }

        @Bean
        DirectMessageService directMessageService() {
            return mock(DirectMessageService.class);
        }

        @Bean
        DirectMessageConversationJpaRepository directMessageConversationJpaRepository() {
            return mock(DirectMessageConversationJpaRepository.class);
        }

        @Bean
        GroupChatRealtimeService groupChatRealtimeService() {
            return mock(GroupChatRealtimeService.class);
        }

        @Bean
        MentorAccess mentorAccess() {
            return mock(MentorAccess.class);
        }

        @Bean
        SimpMessagingTemplate simpMessagingTemplate() {
            return mock(SimpMessagingTemplate.class);
        }

        @Bean
        JdbcTemplate jdbcTemplate() {
            return mock(JdbcTemplate.class);
        }

        @Bean
        CallRoomJpaRepository callRoomJpaRepository() {
            return mock(CallRoomJpaRepository.class);
        }

        @Bean
        CallAttendanceJpaRepository callAttendanceJpaRepository() {
            return mock(CallAttendanceJpaRepository.class);
        }

        @Bean
        CallDisplayClaimJpaRepository callDisplayClaimJpaRepository() {
            return mock(CallDisplayClaimJpaRepository.class);
        }

        @Bean
        CallGuestInviteJpaRepository callGuestInviteJpaRepository() {
            return mock(CallGuestInviteJpaRepository.class);
        }

        @Bean
        CallGuestCodeJpaRepository callGuestCodeJpaRepository() {
            return mock(CallGuestCodeJpaRepository.class);
        }

        @Bean
        CallQuizSetJpaRepository callQuizSetJpaRepository() {
            return mock(CallQuizSetJpaRepository.class);
        }

        @Bean
        CallQuizCardJpaRepository callQuizCardJpaRepository() {
            return mock(CallQuizCardJpaRepository.class);
        }

        @Bean
        CallEventWindowJpaRepository callEventWindowJpaRepository() {
            return mock(CallEventWindowJpaRepository.class);
        }
    }

    /**
     * The calls.* lines of application.properties as they ship (with no environment set: mesh and no Galène), and the
     * courses.* lines the calls rooms read.
     */
    private static String[] shippedSettings() {
        try {
            Properties file = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application.properties"));
            return file.stringPropertyNames().stream()
                    .filter(key -> key.startsWith("calls.") || key.startsWith("courses."))
                    .map(key -> key + "=" + file.getProperty(key))
                    .toArray(String[]::new);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static ApplicationContextRunner calls() {
        return new ApplicationContextRunner()
                .withUserConfiguration(CallsAndStandIns.class)
                .withPropertyValues(shippedSettings());
    }

    @Test
    void callsStartOnTheShippedMeshSettingWithNoGalene() {
        calls().run(context -> {
            assertThat(context).hasNotFailed();
            CallsProperties properties = context.getBean(CallsProperties.class);
            assertThat(properties.mediaName()).isEqualTo("mesh");
            assertThat(properties.getGalene().isConfigured()).isFalse();
            assertThat(context).hasSingleBean(MeshRelay.class).doesNotHaveBean(GaleneModerators.class)
                    .hasSingleBean(CallMeshRestController.class).hasSingleBean(CallDisplayClaimService.class);
            assertThat(context.getBean(CallMedia.class)).isInstanceOf(MeshRelay.class);
            assertThat(context.getBean(CallKit.class).passGuards()).anyMatch(CallDisplayPassGuard.class::isInstance);
            assertThat(context.getBeansOfType(CallKeyRoute.class).values()).anyMatch(CallDisplayKeyRoute.class::isInstance);
        });
    }

    @Test
    void callsStartOnGalene() {
        calls().withPropertyValues("calls.media=galene", "calls.galene.url=" + CallTestStore.GALENE_URL,
                "calls.galene.key=" + CallTestStore.GALENE_KEY).run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(GaleneModerators.class).doesNotHaveBean(MeshRelay.class)
                            .doesNotHaveBean(CallMeshRestController.class).hasSingleBean(CallDisplayClaimService.class);
                    assertThat(context.getBean(CallMedia.class)).isInstanceOf(GaleneModerators.class);
                });
    }
}
