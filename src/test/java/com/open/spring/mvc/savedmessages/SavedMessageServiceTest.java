package com.open.spring.mvc.savedmessages;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.open.spring.mvc.person.Person;

/** What can be saved, and how what is kept about it is cut to fit. */
class SavedMessageServiceTest {

    @Test
    void onlyADmOrAGroupMessageWithARealIdCanBeSaved() {
        assertTrue(SavedMessageService.isChatType("dm"));
        assertTrue(SavedMessageService.isChatType("group"));
        assertFalse(SavedMessageService.isChatType("DM"));
        assertTrue(SavedMessageService.isMessageId("42"));
        assertTrue(SavedMessageService.isMessageId("0b6f5c1e-8f0a-4c3e-9d5a-1b2c3d4e5f60"));
        assertFalse(SavedMessageService.isMessageId("../etc"));
        assertFalse(SavedMessageService.isMessageId(""));
    }

    @Test
    void anInvalidSaveIsRefusedBeforeTheDatabase() {
        SavedMessageService service = new SavedMessageService(null);
        Person person = new Person();
        ReflectionTestUtils.setField(person, "id", 1L);
        assertThrows(IllegalArgumentException.class, () -> service.save(person, "email", 1L, "42", null));
        assertThrows(IllegalArgumentException.class, () -> service.save(person, "dm", -1L, "42", null));
        assertFalse(service.remove(person, "dm", 1L, "no/slashes"));
    }

    @Test
    void textIsFlattenedAndCutToItsColumn() {
        assertEquals("a b c", SavedMessageService.cut("  a \n b\tc ", 300));
        assertNull(SavedMessageService.cut("   ", 300));
        String cut = SavedMessageService.cut("x".repeat(400), 300);
        assertEquals(300, cut.length());
        assertTrue(cut.endsWith("…"));
    }
}
