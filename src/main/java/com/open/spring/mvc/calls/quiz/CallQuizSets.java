package com.open.spring.mvc.calls.quiz;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.groups.CourseGroupProperties;
import com.open.spring.mvc.person.Person;

/**
 * Quiz sets for a class: 1 to calls.quiz.max-questions questions, each with 2 to 4 choices, the right one,
 * and at most calls.quiz.max-seconds. A teacher's set is approved as it is made (unless kept as a draft); a
 * student's is a draft until they propose it, and only a teacher approves it, after which it is locked to
 * them. Students see their own sets and the titles of approved ones, never another's questions or answers.
 */
@Service
public class CallQuizSets {

    public enum Status { DRAFT, PROPOSED, APPROVED }

    static final int MAX_TITLE = 80;
    static final int MAX_TEXT = 300;
    static final int MAX_CODE = 600;
    static final int MAX_CHOICE = 80;
    static final int MIN_SECONDS = 5;
    static final int DEFAULT_SECONDS = 20;
    private static final ObjectMapper JSON = new ObjectMapper();

    /** One question: its text, an optional code snippet shown as code, the choices and the right one. */
    public record Question(String text, String code, List<String> choices, Integer answer, Integer seconds) {}

    public record SetRequest(String course, String title, List<Question> questions, Boolean propose, Boolean draft) {}

    /** A set as its viewer may see it: questions are null for a student looking at someone else's set. */
    public record SetView(Long id, String course, String title, String status, boolean mine, int count,
            List<Question> questions) {}

    /** An approved set ready to run. */
    public record Ready(CallQuizSetEntity set, List<Question> questions) {}

    private final CallQuizSetJpaRepository table;
    private final CallQuizTeams teams;
    private final CallQuizProperties quiz;
    private final Clock clock;

    @Autowired
    public CallQuizSets(CallQuizSetJpaRepository table, CallQuizTeams teams, CourseGroupProperties courses,
            CallQuizProperties quiz) {
        this(table, teams, courses, quiz, Clock.systemUTC());
    }

    CallQuizSets(CallQuizSetJpaRepository table, CallQuizTeams teams, CourseGroupProperties courses,
            CallQuizProperties quiz, Clock clock) {
        this.table = table;
        this.teams = teams;
        this.quiz = quiz;
        this.clock = clock;
    }

    /** POST /api/calls/quiz-sets. */
    public SetView create(Person person, SetRequest body) {
        if (body == null) {
            throw new CallException(HttpStatus.BAD_REQUEST, "QUIZ_NOT_VALID");
        }
        String course = teams.course(body.course());
        teams.requireInClass(person, course);
        String title = clean(body.title());
        List<Question> questions = valid(title, body.questions());
        Instant now = clock.instant();
        CallQuizSetEntity set = new CallQuizSetEntity();
        set.setOwnerUid(person.getUid());
        set.setCourse(course);
        set.setCreatedAt(now);
        fill(set, title, questions, now);
        boolean staff = CallRoles.isStaff(person);
        if (staff && !Boolean.TRUE.equals(body.draft())) {
            set.setStatus(Status.APPROVED.name());
            set.setApprovedByUid(person.getUid());
        } else {
            set.setStatus(!staff && Boolean.TRUE.equals(body.propose()) ? Status.PROPOSED.name() : Status.DRAFT.name());
        }
        return view(table.save(set), person);
    }

    /** PUT /api/calls/quiz-sets/{id}: its owner while it isn't approved, or staff at any time. */
    public SetView update(Person person, long id, SetRequest body) {
        CallQuizSetEntity set = found(id);
        boolean staff = CallRoles.isStaff(person);
        if (!staff && !person.getUid().equals(set.getOwnerUid())) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_YOURS");
        }
        if (!staff && Status.APPROVED.name().equals(set.getStatus())) {
            throw new CallException(HttpStatus.FORBIDDEN, "QUIZ_LOCKED");
        }
        if (body == null) {
            throw new CallException(HttpStatus.BAD_REQUEST, "QUIZ_NOT_VALID");
        }
        String title = clean(body.title());
        fill(set, title, valid(title, body.questions()), clock.instant());
        if (staff && Boolean.TRUE.equals(body.draft())) {
            set.setStatus(Status.DRAFT.name());
            set.setApprovedByUid(null);
        } else if (!staff) {
            set.setStatus(Boolean.TRUE.equals(body.propose()) ? Status.PROPOSED.name() : Status.DRAFT.name());
        }
        return view(table.save(set), person);
    }

    /** DELETE /api/calls/quiz-sets/{id}: its owner while it isn't approved, or staff. */
    public void delete(Person person, long id) {
        CallQuizSetEntity set = found(id);
        boolean staff = CallRoles.isStaff(person);
        if (!staff && !person.getUid().equals(set.getOwnerUid())) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_YOURS");
        }
        if (!staff && Status.APPROVED.name().equals(set.getStatus())) {
            throw new CallException(HttpStatus.FORBIDDEN, "QUIZ_LOCKED");
        }
        table.delete(set);
    }

    /** POST /api/calls/quiz-sets/{id}/approve: staff only. */
    public SetView approve(Person person, long id) {
        CallRoles.requireStaff(person);
        CallQuizSetEntity set = found(id);
        set.setStatus(Status.APPROVED.name());
        set.setApprovedByUid(person.getUid());
        set.setUpdatedAt(clock.instant());
        return view(table.save(set), person);
    }

    /** GET /api/calls/quiz-sets?course=CSA. */
    public List<SetView> list(Person person, String course) {
        String name = teams.course(course);
        teams.requireInClass(person, name);
        boolean staff = CallRoles.isStaff(person);
        return table.findByCourseOrderByUpdatedAtDesc(name).stream()
                .filter(set -> staff || person.getUid().equals(set.getOwnerUid())
                        || Status.APPROVED.name().equals(set.getStatus()))
                .map(set -> view(set, person))
                .toList();
    }

    /** An approved set of this class, for a run: 409 QUIZ_NOT_APPROVED otherwise. */
    public Ready ready(Long id, String course) {
        CallQuizSetEntity set = id == null ? null : table.findById(id).orElse(null);
        if (set == null || !Status.APPROVED.name().equals(set.getStatus()) || !set.getCourse().equals(course)) {
            throw new CallException(HttpStatus.CONFLICT, "QUIZ_NOT_APPROVED");
        }
        return new Ready(set, read(set));
    }

    // ---- inside ----

    private CallQuizSetEntity found(long id) {
        return table.findById(id).orElseThrow(() -> new CallException(HttpStatus.NOT_FOUND, "QUIZ_NOT_FOUND"));
    }

    private SetView view(CallQuizSetEntity set, Person viewer) {
        boolean mine = viewer.getUid().equals(set.getOwnerUid());
        List<Question> questions = read(set);
        boolean full = mine || CallRoles.isStaff(viewer);
        return new SetView(set.getId(), set.getCourse(), set.getTitle(), set.getStatus(), mine, questions.size(),
                full ? questions : null);
    }

    private void fill(CallQuizSetEntity set, String title, List<Question> questions, Instant now) {
        set.setTitle(title);
        try {
            set.setQuestions(JSON.writeValueAsString(questions));
        } catch (JsonProcessingException e) {
            throw new CallException(HttpStatus.BAD_REQUEST, "QUIZ_NOT_VALID");
        }
        set.setUpdatedAt(now);
    }

    private static List<Question> read(CallQuizSetEntity set) {
        try {
            return JSON.readValue(set.getQuestions(), new TypeReference<List<Question>>() {});
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    // The title and questions, cleaned, or 400 QUIZ_NOT_VALID.
    private List<Question> valid(String title, List<Question> questions) {
        if (title.isEmpty() || title.length() > MAX_TITLE || questions == null || questions.isEmpty()
                || questions.size() > quiz.getMaxQuestions()) {
            throw new CallException(HttpStatus.BAD_REQUEST, "QUIZ_NOT_VALID");
        }
        List<Question> cleaned = new ArrayList<>();
        for (Question question : questions) {
            if (question == null || question.choices() == null) {
                throw new CallException(HttpStatus.BAD_REQUEST, "QUIZ_NOT_VALID");
            }
            String text = clean(question.text());
            String code = question.code() == null ? null : question.code().replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", "").strip();
            List<String> choices = question.choices().stream().map(CallQuizSets::clean).toList();
            int seconds = question.seconds() == null ? DEFAULT_SECONDS : question.seconds();
            boolean ok = !text.isEmpty() && text.length() <= MAX_TEXT
                    && (code == null || code.length() <= MAX_CODE)
                    && choices.size() >= 2 && choices.size() <= 4
                    && choices.stream().allMatch(choice -> !choice.isEmpty() && choice.length() <= MAX_CHOICE)
                    && question.answer() != null && question.answer() >= 0 && question.answer() < choices.size()
                    && seconds >= MIN_SECONDS && seconds <= quiz.getMaxSeconds();
            if (!ok) {
                throw new CallException(HttpStatus.BAD_REQUEST, "QUIZ_NOT_VALID");
            }
            cleaned.add(new Question(text, code == null || code.isEmpty() ? null : code, choices, question.answer(), seconds));
        }
        return cleaned;
    }

    static String clean(String text) {
        return text == null ? "" : text.replaceAll("\\p{Cntrl}", "").strip();
    }
}
