package com.open.spring.mvc.calls.code;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import com.open.spring.mvc.github.GitHubException;
import com.open.spring.mvc.github.GitHubReader;

/**
 * GitHub's reader is outside the calls packages, so code together takes it through an ObjectProvider: the calls
 * beans boot without it (CallsBootTest wires only the calls packages), and then every read is GITHUB_OFF and the
 * walkthrough switch is off.
 */
class CallGitHubSharesTest {

    @Test
    void withNoGitHubReaderReadsAreOff() {
        CallGitHubShares shares = new CallGitHubShares(null, null, new CallGitHubShareSettings(),
                new StaticListableBeanFactory().getBeanProvider(GitHubReader.class));

        assertFalse(shares.on());
        assertEquals(GitHubException.Code.OFF, assertThrows(GitHubException.class, shares::reader).getCode());
    }
}
