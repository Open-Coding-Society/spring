package com.open.spring.mvc.person;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Person.init seeds the default accounts from .env settings. A server configured only through
 * environment variables has no .env file, and the password reset routes call Person.init to
 * refuse resets for the default accounts, so a missing file must not stop it.
 * FAKE TEST DATA: the folders and accounts are made up.
 */
class PersonInitWithoutDotenvTest {

    @Test
    void aFolderWithoutADotenvFileGivesTheDefaultAccounts(@TempDir Path empty) {
        Person[] people = Person.init("Fake-test-pass1!", Person.loadDotenv(empty.toString()));

        assertTrue(people.length > 0);
        assertTrue(Arrays.stream(people).noneMatch(p -> p.getUid() == null || p.getUid().isBlank()));
    }

    @Test
    void aDotenvFileInTheFolderIsStillRead(@TempDir Path folder) throws Exception {
        Files.writeString(folder.resolve(".env"), "ADMIN_UID=fake-test-admin\n");

        Person[] people = Person.init("Fake-test-pass1!", Person.loadDotenv(folder.toString()));

        assertEquals(1, Arrays.stream(people).filter(p -> p.getUid().equals("fake-test-admin")).count());
        assertFalse(Arrays.stream(people).anyMatch(p -> p.getUid().equals("admin")));
    }
}
