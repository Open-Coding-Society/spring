package com.open.spring.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;

import javax.crypto.SecretKey;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.util.ReflectionTestUtils;

import com.open.spring.mvc.person.PersonJpaRepository;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

/**
 * The JWT signing secret used to default to a value committed to this public repository, so
 * anyone could sign a token saying they were the admin. That value, or no value, must never
 * be the key tokens are checked with.
 */
class JwtSecretDefaultTest {

    private JwtTokenUtil tokenUtil(String secret) {
        JwtTokenUtil util = new JwtTokenUtil();
        ReflectionTestUtils.setField(util, "secret", secret);
        ReflectionTestUtils.setField(util, "personJpaRepository", mock(PersonJpaRepository.class));
        ReflectionTestUtils.setField(util, "tokenValiditySeconds", 3600L);
        return util;
    }

    // What an attacker builds from the repository alone.
    private String forgedAdminToken() {
        SecretKey publicKey = Keys.hmacShaKeyFor(Base64.getDecoder().decode(JwtTokenUtil.PUBLIC_SAMPLE_SECRET));
        return Jwts.builder()
                .claims(Map.of("roles", List.of("ROLE_ADMIN"), "tokenVersion", 0L))
                .subject("admin")
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 3_600_000))
                .signWith(publicKey)
                .compact();
    }

    @Test
    void aTokenSignedWithThePublicSampleSecretIsRefusedWhenNoSecretIsSet() {
        JwtTokenUtil util = tokenUtil("");
        assertThrows(Exception.class, () -> util.getUsernameFromToken(forgedAdminToken()));
    }

    @Test
    void thePublicSampleSecretIsNotUsedEvenWhenConfigured() {
        JwtTokenUtil util = tokenUtil(JwtTokenUtil.PUBLIC_SAMPLE_SECRET);
        assertThrows(Exception.class, () -> util.getUsernameFromToken(forgedAdminToken()));
    }

    @Test
    void withNoSecretTheAppStillSignsAndReadsItsOwnTokens() {
        JwtTokenUtil util = tokenUtil(null);
        UserDetails user = User.withUsername("toby").password("x").authorities("ROLE_STUDENT").build();
        String token = util.generateToken(user, List.of("ROLE_STUDENT"));
        assertEquals("toby", util.getUsernameFromToken(token));
    }

    @Test
    void aConfiguredSecretIsTheSigningKey() {
        byte[] raw = new byte[64];
        raw[0] = 7;
        String configured = Base64.getEncoder().encodeToString(raw);
        JwtTokenUtil util = tokenUtil(configured);
        String token = Jwts.builder().subject("toby")
                .expiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(Keys.hmacShaKeyFor(raw)).compact();
        assertEquals("toby", util.getUsernameFromToken(token));
    }
}
