package com.open.spring.system;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.web.embedded.EmbeddedWebServerFactoryCustomizerAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The address the app sees for a request that came through nginx. nginx appends the real
 * client address to any X-Forwarded-For the client sent itself, so only the rightmost entry
 * can be trusted. The login lockout and the rate limit are keyed by this address; when the
 * client's own first entry was used, changing it on every try made both limits useless.
 * Runs the real application.properties on an embedded Tomcat, where the setting takes effect.
 */
@SpringBootTest(classes = ForwardedForTest.EchoApp.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ForwardedForTest {

    @SpringBootConfiguration
    @ImportAutoConfiguration({ServletWebServerFactoryAutoConfiguration.class, EmbeddedWebServerFactoryCustomizerAutoConfiguration.class,
            DispatcherServletAutoConfiguration.class, WebMvcAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class})
    static class EchoApp {
        @RestController
        static class Echo {
            @GetMapping("/echo-remote")
            String remote(HttpServletRequest request) {
                return request.getRemoteAddr() + " " + request.getScheme();
            }
        }
    }

    @Autowired
    private TestRestTemplate rest;

    private String seen(String forwardedFor) {
        HttpHeaders headers = new HttpHeaders();
        headers.add("X-Forwarded-For", forwardedFor);
        headers.add("X-Forwarded-Proto", "https");
        return rest.exchange("/echo-remote", HttpMethod.GET, new HttpEntity<>(headers), String.class).getBody();
    }

    @Test
    void aClientWrittenForwardedForIsNotTheAddress() {
        // The test client connects from 127.0.0.1, standing in for nginx (a private address).
        assertEquals("203.0.113.50 https", seen("198.51.100.7, 203.0.113.50"));
        assertEquals("203.0.113.50 https", seen("127.0.0.1, 203.0.113.50"));
    }

    @Test
    void theRealClientAddressFromNginxIsStillUsed() {
        assertEquals("203.0.113.50 https", seen("203.0.113.50"));
    }
}
