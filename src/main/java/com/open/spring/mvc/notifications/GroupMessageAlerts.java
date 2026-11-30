package com.open.spring.mvc.notifications;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.open.spring.mvc.groups.GroupChatMessage;
import com.open.spring.mvc.groups.Groups;
import com.open.spring.mvc.groups.GroupsJpaRepository;
import com.open.spring.mvc.person.Person;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Who hears about a new group message outside the chat. A group can be a whole class, so not
 * everyone does, only, as in Slack:
 * <ul>
 *   <li>the members it @mentions (see {@link MentionParser});</li>
 *   <li>for a thread reply ({@code [[thread:<id>]]}), whoever wrote the message the thread is
 *   under and everyone who already replied in it.</li>
 * </ul>
 * Each gets a phone push (unless they've paused notifications) and an email and text through
 * {@link MessageNotificationService}. The sender never hears about their own message.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class GroupMessageAlerts {

    private final MessageNotificationService notifications;
    private final GroupsJpaRepository groupsRepository;
    private final PlatformTransactionManager transactionManager;

    /** What to send, worked out inside a read-only transaction and sent after it. */
    record Plan(List<Person> people, MessageNotificationService.Alert alert, String pushTitle) {
    }

    /**
     * Called by GroupChatRealtimeService once a message is saved and broadcast. {@code saved}
     * is the group's messages after the save, which is where a thread's earlier replies are
     * found. Never throws: an alert that can't be worked out leaves the message sent.
     *
     * The group is read in a read-only transaction of its own (its members load lazily, and
     * spring.jpa.open-in-view=false), and everything is sent after that transaction ends, so
     * nothing here can fail the send that called it.
     */
    public void afterMessage(Long groupId, GroupChatMessage message, List<GroupChatMessage> saved, String senderUid) {
        try {
            TransactionTemplate readOnly = new TransactionTemplate(transactionManager);
            readOnly.setReadOnly(true);
            Plan plan = readOnly.execute(status -> plan(groupId, message, saved, senderUid));
            if (plan == null) {
                return;
            }
            for (Person person : plan.people()) {
                notifications.pushUnlessSnoozed(person, plan.pushTitle(), message.getMessage(), plan.alert().path(),
                        plan.alert().conversation());
            }
            notifications.notify(plan.people().stream().map(MessageNotificationService.Recipient::of).toList(), plan.alert());
        } catch (RuntimeException ex) {
            log.warn("Could not work out the alerts for a message in group {}: {}", groupId, ex.getMessage());
        }
    }

    private Plan plan(Long groupId, GroupChatMessage message, List<GroupChatMessage> saved, String senderUid) {
        Groups group = groupsRepository.findById(groupId).orElse(null);
        if (group == null) {
            return null;
        }
        List<Person> recipients = recipientsFor(group, message, saved, senderUid);
        if (recipients.isEmpty()) {
            return null;
        }
        // Read every field the senders need now, while the session is open.
        recipients.forEach(person -> {
            person.getEmail();
            person.getName();
        });
        boolean threadReply = MentionParser.threadParent(message.getMessage()).isPresent();
        String sender = message.getAuthor() == null ? "Someone" : message.getAuthor();
        String headline = threadReply
                ? sender + " replied in a thread in " + group.getName()
                : sender + " mentioned you in " + group.getName();
        MessageNotificationService.Alert alert = new MessageNotificationService.Alert(
                headline, sender, group.getName(), message.getMessage(), "/dm?group=" + group.getId(), "group-" + group.getId());
        return new Plan(List.copyOf(recipients), alert, sender + " · " + group.getName());
    }

    /** The members to tell, in the group's own order, without the sender. Pure but for the inputs. */
    static List<Person> recipientsFor(Groups group, GroupChatMessage message, List<GroupChatMessage> saved, String senderUid) {
        if (group == null || message == null || !MessageNotificationService.worthAlerting(message.getMessage())) {
            return List.of();
        }
        List<Person> members = group.getGroupMembers() == null ? List.of() : group.getGroupMembers();
        Map<String, Person> byUid = members.stream()
                .filter(person -> person != null && person.getUid() != null)
                .collect(Collectors.toMap(Person::getUid, Function.identity(), (first, second) -> first));

        Set<Long> wanted = new LinkedHashSet<>(MentionParser.mentioned(message.getMessage(), members.stream()
                .filter(Objects::nonNull)
                .map(person -> new MentionParser.Member(person.getId(), person.getName(), person.getUid()))
                .toList()));

        MentionParser.threadParent(message.getMessage()).ifPresent(parentId -> {
            for (GroupChatMessage other : saved == null ? List.<GroupChatMessage>of() : saved) {
                boolean isParent = parentId.equals(other.getId());
                boolean inThread = MentionParser.threadParent(other.getMessage()).filter(parentId::equals).isPresent();
                if ((isParent || inThread) && other.getAuthor_uid() != null && byUid.containsKey(other.getAuthor_uid())) {
                    wanted.add(byUid.get(other.getAuthor_uid()).getId());
                }
            }
        });

        List<Person> recipients = new ArrayList<>();
        for (Person person : members) {
            if (person != null && wanted.contains(person.getId()) && !Objects.equals(person.getUid(), senderUid)) {
                recipients.add(person);
            }
        }
        return recipients;
    }
}
