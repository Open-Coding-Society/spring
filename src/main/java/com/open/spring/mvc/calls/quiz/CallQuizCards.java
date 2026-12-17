package com.open.spring.mvc.calls.quiz;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.person.Person;
import com.open.spring.mvc.person.PersonJpaRepository;

/**
 * Paper answer cards: staff give each student in a class a numbered card (A to D on its edges), and the
 * teacher's scanner reads the cards held up into that student's answer. A new list replaces the class's old
 * one. Only staff read or change it; the TV never sees which card is whose.
 */
@Service
public class CallQuizCards {

    /** The highest card number: a class set fits on a few printed sheets. */
    static final int MAX_CARD = 99;

    public record Assignment(Integer card, String uid) {}

    public record CardsRequest(String course, List<Assignment> assignments) {}

    public record Card(int card, String uid, String name) {}

    public record Cards(String course, List<Card> cards) {}

    private final CallQuizCardJpaRepository table;
    private final CallQuizTeams teams;
    private final PersonJpaRepository people;
    private final Clock clock;

    @Autowired
    public CallQuizCards(CallQuizCardJpaRepository table, CallQuizTeams teams, PersonJpaRepository people) {
        this(table, teams, people, Clock.systemUTC());
    }

    CallQuizCards(CallQuizCardJpaRepository table, CallQuizTeams teams, PersonJpaRepository people, Clock clock) {
        this.table = table;
        this.teams = teams;
        this.people = people;
        this.clock = clock;
    }

    /** PUT /api/calls/quiz/cards: 403 NOT_STAFF, 400 CARDS_NOT_VALID, 404 UNKNOWN_CONTEXT. */
    @Transactional
    public Cards assign(Person person, CardsRequest body) {
        CallRoles.requireStaff(person);
        if (body == null) {
            throw notValid();
        }
        String course = teams.course(body.course());
        List<Assignment> assignments = body.assignments() == null ? List.of() : body.assignments();
        Set<Integer> numbers = new HashSet<>();
        Set<String> holders = new HashSet<>();
        Instant now = clock.instant();
        List<CallQuizCardEntity> rows = new ArrayList<>();
        for (Assignment assignment : assignments) {
            if (assignment == null || assignment.card() == null || assignment.card() < 1 || assignment.card() > MAX_CARD
                    || assignment.uid() == null || !numbers.add(assignment.card()) || !holders.add(assignment.uid())) {
                throw notValid();
            }
            Person student = people.findByUid(assignment.uid());
            if (student == null || CallRoles.isStaff(student) || !teams.inClass(student, course)) {
                throw notValid();
            }
            CallQuizCardEntity row = new CallQuizCardEntity();
            row.setCourse(course);
            row.setCardNumber(assignment.card());
            row.setStudentUid(student.getUid());
            row.setCreatedAt(now);
            rows.add(row);
        }
        table.deleteByCourse(course);
        try {
            table.saveAll(rows);
        } catch (DataIntegrityViolationException e) {
            throw notValid();
        }
        return read(course);
    }

    /** GET /api/calls/quiz/cards?course=CSA: staff only. */
    public Cards list(Person person, String course) {
        CallRoles.requireStaff(person);
        return read(teams.course(course));
    }

    /** Each card number of the class and its student's uid, for the scanner's answers. */
    public Map<Integer, String> holders(String course) {
        Map<Integer, String> holders = new LinkedHashMap<>();
        table.findByCourseOrderByCardNumberAsc(course).forEach(card -> holders.put(card.getCardNumber(), card.getStudentUid()));
        return holders;
    }

    private Cards read(String course) {
        List<Card> cards = table.findByCourseOrderByCardNumberAsc(course).stream()
                .map(card -> {
                    Person student = people.findByUid(card.getStudentUid());
                    return new Card(card.getCardNumber(), card.getStudentUid(), student == null ? "" : student.getName());
                })
                .toList();
        return new Cards(course, cards);
    }

    private static CallException notValid() {
        return new CallException(HttpStatus.BAD_REQUEST, "CARDS_NOT_VALID");
    }
}
