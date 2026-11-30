package com.open.spring.mvc.notifications;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.LongStream;

import org.junit.jupiter.api.Test;

/** Who a group message @mentions, and which thread a reply is in. */
class MentionParserTest {

    private static final List<MentionParser.Member> TEAM = List.of(
            new MentionParser.Member(1L, "Ada Lovelace", "ada"),
            new MentionParser.Member(2L, "Adam Smith", "adam"),
            new MentionParser.Member(3L, "Grace Hopper", "grace"));

    @Test
    void aMentionIsTheNameOrTheUidAfterAnAt() {
        assertEquals(Set.of(1L), MentionParser.mentioned("<b>@Ada Lovelace</b> can you look?", TEAM));
        assertEquals(Set.of(3L), MentionParser.mentioned("thanks @grace!", TEAM));
        assertEquals(Set.of(1L, 3L), MentionParser.mentioned("@ada and @Grace Hopper", TEAM));
    }

    @Test
    void oneNameDoesNotMatchTheStartOfAnother() {
        assertEquals(Set.of(2L), MentionParser.mentioned("ping @adam", TEAM));
        assertTrue(MentionParser.mentioned("email ada@example.com", TEAM).isEmpty());
        assertTrue(MentionParser.mentioned("no mentions here", TEAM).isEmpty());
    }

    @Test
    void aQuoteOrCodeIsNotAMention() {
        String reply = "[[reply:5|Grace|%40ada%20look]] sure";
        assertTrue(MentionParser.mentioned(reply, TEAM).isEmpty());
        String code = "[[code:java|String s %3D %22@ada%22;]] see above";
        assertTrue(MentionParser.mentioned(code, TEAM).isEmpty());
    }

    @Test
    void hereMentionsEveryoneButOnlyInASmallGroup() {
        assertEquals(Set.of(1L, 2L, 3L), MentionParser.mentioned("@here standup in 5", TEAM));
        assertTrue(MentionParser.mentionsWholeGroup("hey @channel"));
        List<MentionParser.Member> wholeClass = new ArrayList<>();
        LongStream.rangeClosed(1, MentionParser.WHOLE_GROUP_LIMIT + 1)
                .forEach(id -> wholeClass.add(new MentionParser.Member(id, "Student " + id, "s" + id)));
        assertTrue(MentionParser.mentioned("@everyone test tomorrow", wholeClass).isEmpty());
    }

    @Test
    void aThreadReplyNamesItsParent() {
        assertEquals(Optional.of("4f1c-77"), MentionParser.threadParent("[[thread:4f1c-77]] agreed"));
        assertFalse(MentionParser.threadParent("agreed [[thread:4f1c-77]]").isPresent());
        assertFalse(MentionParser.threadParent(null).isPresent());
        assertEquals("agreed", MentionParser.plainText("[[thread:4f1c-77]] <i>agreed</i>"));
    }
}
