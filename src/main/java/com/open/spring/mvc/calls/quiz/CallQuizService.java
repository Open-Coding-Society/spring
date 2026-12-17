package com.open.spring.mvc.calls.quiz;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.open.spring.mvc.calls.CallContextType;
import com.open.spring.mvc.calls.CallDirectory;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.CallPolicySettings;
import com.open.spring.mvc.calls.CallRoomEntity;
import com.open.spring.mvc.calls.CallRoomService;
import com.open.spring.mvc.calls.CallScheduler;
import com.open.spring.mvc.calls.lifecycle.CallEnded;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.person.Person;
import com.open.spring.mvc.person.PersonJpaRepository;

/**
 * The TV quiz, run in a class's call. A moderator starts an approved set of that class, moves to each
 * question, reveals it and ends the quiz; phones in the class read it (with an ETag, so a poll that changes
 * nothing is a 304) and answer each question once, until its time is up. The TV and the call see how many
 * answered and, after the reveal, how many chose each answer; at the end they see team totals for a minute.
 * Nothing names who answered what, and nobody is ranked. Runs live in memory: a restart ends them.
 */
@Service
public class CallQuizService {

    /** How long the TV shows the team totals before it goes back to its signage. */
    static final Duration TOTALS_SHOWN = Duration.ofSeconds(60);
    /** Answers arriving together are published to the call once a second, not one by one. */
    static final Duration ANSWERS_PUBLISHED = Duration.ofSeconds(1);

    public enum State { WAITING, QUESTION, REVEALED, ENDED }

    public record StartRequest(Long setId) {}

    public record AnswerRequest(Integer index, Integer choice) {}

    public record CardAnswer(Integer card, Integer choice) {}

    public record CardAnswersRequest(Integer index, List<CardAnswer> answers) {}

    /** The answer that stands for this person and question: the first one. */
    public record Answered(int index, int choice) {}

    /** What the scanner's cards did: counted, cards nobody holds, cards whose student had answered already. */
    public record CardsRead(int counted, List<Integer> unassigned, List<Integer> already) {}

    /** A phone's view of the quiz and its ETag. */
    public record PhoneView(Map<String, Object> body, String etag) {}

    private static final class Run {
        final long id;
        final long roomId;
        final String roomName;
        final String course;
        final String title;
        final List<CallQuizSets.Question> questions;
        final List<Map<String, Integer>> answers = new ArrayList<>();
        // Who opened the quiz on a phone or answered, and their team: "Answered 9 of 12 teams".
        final Map<String, String> players = new LinkedHashMap<>();
        State state = State.WAITING;
        int index = -1;
        Instant endsAt;
        long version = 1;
        List<Map<String, Object>> totals = List.of();

        Run(long id, CallRoomEntity room, String course, String title, List<CallQuizSets.Question> questions) {
            this.id = id;
            this.roomId = room.getId();
            this.roomName = room.getRoomName();
            this.course = course;
            this.title = title;
            this.questions = questions;
            questions.forEach(question -> answers.add(new LinkedHashMap<>()));
        }

        CallQuizSets.Question question() {
            return index < 0 || index >= questions.size() ? null : questions.get(index);
        }
    }

    private final CallQuizSets sets;
    private final CallQuizCards cards;
    private final CallQuizTeams teams;
    private final CallRoomService rooms;
    private final CallDirectory directory;
    private final CallPolicySettings policy;
    private final PersonJpaRepository people;
    private final CallQuizProperties quiz;
    private final CallScheduler scheduler;
    private final Clock clock;
    private final Map<Long, Run> runs = new HashMap<>();
    private final Set<Long> publishing = new HashSet<>();
    private long nextRun = 1;

    @Autowired
    public CallQuizService(CallQuizSets sets, CallQuizCards cards, CallQuizTeams teams, CallRoomService rooms,
            CallDirectory directory, CallPolicySettings policy, PersonJpaRepository people, CallQuizProperties quiz,
            CallScheduler scheduler) {
        this(sets, cards, teams, rooms, directory, policy, people, quiz, scheduler, Clock.systemUTC());
    }

    CallQuizService(CallQuizSets sets, CallQuizCards cards, CallQuizTeams teams, CallRoomService rooms,
            CallDirectory directory, CallPolicySettings policy, PersonJpaRepository people, CallQuizProperties quiz,
            CallScheduler scheduler, Clock clock) {
        this.sets = sets;
        this.cards = cards;
        this.teams = teams;
        this.rooms = rooms;
        this.directory = directory;
        this.policy = policy;
        this.people = people;
        this.quiz = quiz;
        this.scheduler = scheduler;
        this.clock = clock;
    }

    // ---- the moderator's steps ----

    /** POST /api/calls/{id}/quiz/start {setId}: 409 QUIZ_NEEDS_CLASS outside a class call, QUIZ_NOT_APPROVED. */
    public Map<String, Object> start(Person person, long callId, StartRequest body) {
        CallRoomEntity room = moderated(person, callId);
        if (room.getContextType() != CallContextType.COURSE) {
            throw new CallException(HttpStatus.CONFLICT, "QUIZ_NEEDS_CLASS");
        }
        String course = teams.course(room.getContextKey());
        CallQuizSets.Ready ready = sets.ready(body == null ? null : body.setId(), course);
        Map<String, Object> status;
        synchronized (this) {
            Run run = new Run(nextRun++, room, course, ready.set().getTitle(), ready.questions());
            runs.put(room.getId(), run);
            status = status(run, clock.instant());
        }
        directory.publish(room.getRoomName());
        return status;
    }

    /** POST /api/calls/{id}/quiz/next: the next question, at once; after the last one the quiz ends. */
    public Map<String, Object> next(Person person, long callId) {
        CallRoomEntity room = moderated(person, callId);
        Map<String, Object> status;
        synchronized (this) {
            Run run = running(room);
            if (run.state == State.ENDED) {
                throw closed();
            }
            if (run.index + 1 >= run.questions.size()) {
                finish(run);
            } else {
                run.index++;
                run.state = State.QUESTION;
                Instant now = clock.instant();
                run.endsAt = now.plusSeconds(run.question().seconds());
                run.version++;
                long runId = run.id;
                int index = run.index;
                // When time is up, the call and the TV hear it even if nobody answers.
                scheduler.schedule(() -> timeUp(room.getId(), runId, index), Duration.between(now, run.endsAt));
            }
            status = status(run, clock.instant());
        }
        directory.publish(room.getRoomName());
        return status;
    }

    /** POST /api/calls/{id}/quiz/reveal: answers close and everyone sees the right one and the counts. */
    public Map<String, Object> reveal(Person person, long callId) {
        CallRoomEntity room = moderated(person, callId);
        Map<String, Object> status;
        synchronized (this) {
            Run run = running(room);
            if (run.state == State.QUESTION) {
                run.state = State.REVEALED;
                run.version++;
            } else if (run.state != State.REVEALED) {
                throw closed();
            }
            status = status(run, clock.instant());
        }
        directory.publish(room.getRoomName());
        return status;
    }

    /** POST /api/calls/{id}/quiz/end: team totals for a minute, then the quiz is gone. */
    public Map<String, Object> end(Person person, long callId) {
        CallRoomEntity room = moderated(person, callId);
        Map<String, Object> status;
        synchronized (this) {
            Run run = running(room);
            if (run.state != State.ENDED) {
                finish(run);
            }
            status = status(run, clock.instant());
        }
        directory.publish(room.getRoomName());
        return status;
    }

    /**
     * POST /api/calls/{id}/quiz/card-answers {index, answers: [{card, choice}]}: the cards a moderator's
     * scanner read, each as its student's answer, until the reveal. A student who answered already keeps that
     * answer; a card nobody holds is reported back.
     */
    public CardsRead cardAnswers(Person person, long callId, CardAnswersRequest body) {
        CallRoomEntity room = moderated(person, callId);
        if (body == null || body.index() == null || body.answers() == null) {
            throw notValid();
        }
        CardsRead read;
        synchronized (this) {
            Run run = runs.get(room.getId());
            if (run == null || run.state != State.QUESTION || body.index() != run.index) {
                throw closed();
            }
            int choices = run.question().choices().size();
            for (CardAnswer answer : body.answers()) {
                if (answer == null || answer.card() == null || answer.choice() == null || answer.choice() < 0
                        || answer.choice() >= choices) {
                    throw notValid();
                }
            }
            Map<Integer, String> holders = cards.holders(run.course);
            Map<String, Integer> answers = run.answers.get(run.index);
            int counted = 0;
            List<Integer> unassigned = new ArrayList<>();
            List<Integer> already = new ArrayList<>();
            for (CardAnswer answer : body.answers()) {
                String uid = holders.get(answer.card());
                if (uid == null) {
                    unassigned.add(answer.card());
                } else if (answers.containsKey(uid)) {
                    already.add(answer.card());
                } else {
                    answers.put(uid, answer.choice());
                    run.players.computeIfAbsent(uid, key -> teamOfUid(key, run.course));
                    counted++;
                }
            }
            read = new CardsRead(counted, unassigned, already);
        }
        publishSoon(room);
        return read;
    }

    // ---- the phones ----

    /** GET /api/calls/{id}/quiz: what this phone shows now, and its ETag. */
    public PhoneView view(Person person, long callId) {
        CallRoomEntity room = rooms.find(person, callId);
        Instant now = clock.instant();
        synchronized (this) {
            Run run = runs.get(room.getId());
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("pollMs", quiz.getPollMs());
            body.put("serverTime", now.toString());
            if (run == null) {
                body.put("state", "none");
                return withETag(body, "\"quiz-none\"");
            }
            String team = teams.teamOf(person, run.course);
            if (!CallRoles.isStaff(person)) {
                run.players.putIfAbsent(person.getUid(), team);
            }
            body.put("state", run.state.name().toLowerCase());
            body.put("callId", run.roomId);
            body.put("title", run.title);
            body.put("count", run.questions.size());
            body.put("index", run.index);
            body.put("team", team);
            Integer mine = null;
            if (run.state == State.QUESTION || run.state == State.REVEALED) {
                mine = run.answers.get(run.index).get(person.getUid());
                body.put("question", question(run.question()));
                body.put("endsAt", run.endsAt.toString());
                body.put("open", run.state == State.QUESTION && now.isBefore(run.endsAt));
                body.put("mine", mine == null ? Map.of() : Map.of("choice", mine));
            }
            if (run.state == State.REVEALED) {
                body.put("answered", run.answers.get(run.index).size());
                body.put("reveal", reveal(run));
            }
            if (run.state == State.ENDED) {
                body.put("teams", run.totals);
            }
            boolean open = run.state == State.QUESTION && now.isBefore(run.endsAt);
            String etag = "\"quiz-" + run.id + "-" + run.version + "-" + (open ? 1 : 0) + "-" + (mine == null ? "x" : mine) + "\"";
            return withETag(body, etag);
        }
    }

    // The ETag goes in the body too: a page on another origin can't read the header, and asks with this.
    private static PhoneView withETag(Map<String, Object> body, String etag) {
        body.put("etag", etag);
        return new PhoneView(body, etag);
    }

    /**
     * POST /api/calls/{id}/quiz/answer {index, choice}: the first answer to a question stands. 409
     * QUIZ_CLOSED when it isn't that question's time, 400 QUIZ_NOT_VALID for a choice it doesn't have.
     */
    public Answered answer(Person person, long callId, AnswerRequest body) {
        CallRoomEntity room = rooms.find(person, callId);
        if (body == null || body.index() == null || body.choice() == null) {
            throw notValid();
        }
        Answered answered;
        synchronized (this) {
            Run run = runs.get(room.getId());
            if (run == null || run.state != State.QUESTION || body.index() != run.index
                    || !clock.instant().isBefore(run.endsAt)) {
                throw closed();
            }
            if (body.choice() < 0 || body.choice() >= run.question().choices().size()) {
                throw notValid();
            }
            Map<String, Integer> answers = run.answers.get(run.index);
            Integer first = answers.putIfAbsent(person.getUid(), body.choice());
            run.players.putIfAbsent(person.getUid(), teams.teamOf(person, run.course));
            answered = new Answered(run.index, first == null ? body.choice() : first);
        }
        publishSoon(room);
        return answered;
    }

    // ---- the call and the TV ----

    /** The call page's "quiz" section: where the quiz is, how many answered, never who. */
    public synchronized Optional<Object> roomState(CallRoomEntity room) {
        Run run = runs.get(room.getId());
        return run == null ? Optional.empty() : Optional.of(status(run, clock.instant()));
    }

    /** The TV's "quiz" feed: the same, with the class and the call to play in. */
    public synchronized Optional<Object> feed(CallRoomEntity room, Instant now) {
        Run run = runs.get(room.getId());
        if (run == null) {
            return Optional.empty();
        }
        Map<String, Object> feed = status(run, now);
        feed.put("callId", run.roomId);
        feed.put("course", run.course);
        return Optional.of(feed);
    }

    /** The call ended: its quiz ends with it. */
    @EventListener
    public synchronized void ended(CallEnded ended) {
        runs.remove(ended.room().getId());
    }

    // ---- inside ----

    private Map<String, Object> status(Run run, Instant now) {
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("state", run.state.name().toLowerCase());
        status.put("title", run.title);
        status.put("count", run.questions.size());
        status.put("index", run.index);
        CallQuizSets.Question question = run.question();
        if (question != null && run.state != State.ENDED) {
            Map<String, Integer> answers = run.answers.get(run.index);
            status.put("question", question(question));
            status.put("endsAt", run.endsAt.toString());
            status.put("open", run.state == State.QUESTION && now.isBefore(run.endsAt));
            status.put("answered", answers.size());
            status.put("teamsAnswered", (int) answers.keySet().stream().map(run.players::get).distinct().count());
            status.put("teamsPlaying", (int) run.players.values().stream().distinct().count());
            if (run.state == State.REVEALED) {
                status.put("reveal", reveal(run));
            }
        }
        if (run.state == State.ENDED) {
            status.put("teams", run.totals);
        }
        return status;
    }

    private static Map<String, Object> question(CallQuizSets.Question question) {
        Map<String, Object> shown = new LinkedHashMap<>();
        shown.put("text", question.text());
        if (question.code() != null) {
            shown.put("code", question.code());
        }
        shown.put("choices", question.choices());
        shown.put("seconds", question.seconds());
        return shown;
    }

    private static Map<String, Object> reveal(Run run) {
        int[] counts = new int[run.question().choices().size()];
        run.answers.get(run.index).values().forEach(choice -> counts[choice]++);
        Map<String, Object> reveal = new LinkedHashMap<>();
        reveal.put("answer", run.question().answer());
        List<Integer> list = new ArrayList<>();
        for (int count : counts) {
            list.add(count);
        }
        reveal.put("counts", list);
        return reveal;
    }

    // Team totals (right answers), most first; a team that played and got none shows 0.
    private void finish(Run run) {
        Map<String, Integer> points = new LinkedHashMap<>();
        run.players.values().forEach(team -> points.putIfAbsent(team, 0));
        for (int index = 0; index < run.questions.size(); index++) {
            int right = run.questions.get(index).answer();
            run.answers.get(index).forEach((uid, choice) -> {
                if (choice == right) {
                    points.merge(run.players.getOrDefault(uid, CallQuizTeams.CLASS), 1, Integer::sum);
                }
            });
        }
        run.totals = points.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder())
                        .thenComparing(Map.Entry.comparingByKey()))
                .map(entry -> {
                    Map<String, Object> team = new LinkedHashMap<>();
                    team.put("name", entry.getKey());
                    team.put("points", entry.getValue());
                    return team;
                })
                .toList();
        run.state = State.ENDED;
        run.version++;
        long runId = run.id;
        long roomId = run.roomId;
        String roomName = run.roomName;
        scheduler.schedule(() -> {
            boolean removed;
            synchronized (this) {
                Run current = runs.get(roomId);
                removed = current != null && current.id == runId;
                if (removed) {
                    runs.remove(roomId);
                }
            }
            if (removed) {
                directory.publish(roomName);
            }
        }, TOTALS_SHOWN);
    }

    private void timeUp(long roomId, long runId, int index) {
        String roomName;
        synchronized (this) {
            Run run = runs.get(roomId);
            if (run == null || run.id != runId || run.index != index || run.state != State.QUESTION) {
                return;
            }
            run.version++;
            roomName = run.roomName;
        }
        directory.publish(roomName);
    }

    // Once a second at most while answers come in.
    private void publishSoon(CallRoomEntity room) {
        synchronized (this) {
            if (!publishing.add(room.getId())) {
                return;
            }
        }
        scheduler.schedule(() -> {
            synchronized (this) {
                publishing.remove(room.getId());
            }
            directory.publish(room.getRoomName());
        }, ANSWERS_PUBLISHED);
    }

    private String teamOfUid(String uid, String course) {
        Person person = people.findByUid(uid);
        return person == null ? CallQuizTeams.CLASS : teams.teamOf(person, course);
    }

    private Run running(CallRoomEntity room) {
        Run run = runs.get(room.getId());
        if (run == null) {
            throw closed();
        }
        return run;
    }

    private CallRoomEntity moderated(Person person, long callId) {
        if (policy.getModeratorRoles().stream().noneMatch(person::hasRole)) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_A_MODERATOR");
        }
        return rooms.find(person, callId);
    }

    private static CallException closed() {
        return new CallException(HttpStatus.CONFLICT, "QUIZ_CLOSED");
    }

    private static CallException notValid() {
        return new CallException(HttpStatus.BAD_REQUEST, "QUIZ_NOT_VALID");
    }
}
