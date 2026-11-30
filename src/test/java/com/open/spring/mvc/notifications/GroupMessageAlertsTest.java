package com.open.spring.mvc.notifications;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.open.spring.mvc.groups.GroupChatMessage;
import com.open.spring.mvc.groups.Groups;
import com.open.spring.mvc.person.Person;

/** In a group, only the people a message mentions, or whose thread it replies in, hear about it. */
class GroupMessageAlertsTest {

    private static Person person(long id, String uid, String name) {
        Person person = new Person();
        ReflectionTestUtils.setField(person, "id", id);
        person.setUid(uid);
        person.setName(name);
        return person;
    }

    private static final Person ADA = person(1, "ada", "Ada Lovelace");
    private static final Person GRACE = person(2, "grace", "Grace Hopper");
    private static final Person ALAN = person(3, "alan", "Alan Turing");

    private static Groups team() {
        Groups group = new Groups("Team Turing", "3", "CSA", new ArrayList<>(List.of(ADA, GRACE, ALAN)));
        return group;
    }

    private static GroupChatMessage message(String id, Person author, String body) {
        GroupChatMessage message = new GroupChatMessage(author.getName(), author.getUid(), body, "2026-11-29T18:00:00Z", null);
        message.setId(id);
        return message;
    }

    private static List<String> uids(List<Person> people) {
        return people.stream().map(Person::getUid).toList();
    }

    @Test
    void aPlainMessageTellsNobody() {
        GroupChatMessage hello = message("m1", ADA, "hello team");
        assertTrue(GroupMessageAlerts.recipientsFor(team(), hello, List.of(hello), "ada").isEmpty());
    }

    @Test
    void aMentionTellsThePersonMentionedButNeverTheSender() {
        GroupChatMessage ping = message("m1", ADA, "@Grace Hopper and @ada, see this");
        assertEquals(List.of("grace"), uids(GroupMessageAlerts.recipientsFor(team(), ping, List.of(ping), "ada")));
    }

    @Test
    void aThreadReplyTellsTheParentsAuthorAndEveryoneInTheThread() {
        GroupChatMessage parent = message("p1", GRACE, "who has the slides?");
        GroupChatMessage first = message("r1", ALAN, "[[thread:p1]] not me");
        GroupChatMessage second = message("r2", ADA, "[[thread:p1]] I do");
        List<GroupChatMessage> saved = List.of(parent, first, second);
        assertEquals(List.of("grace", "alan"), uids(GroupMessageAlerts.recipientsFor(team(), second, saved, "ada")));
    }
}
