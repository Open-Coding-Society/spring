package com.open.spring.mvc.github.ship;

import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.calls.CallApiRestController;
import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.github.GitHubBudget.Priority;
import com.open.spring.mvc.github.GitHubTeamRepos;
import com.open.spring.mvc.person.Person;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Built in public (docs/github-showcase.md). GET /api/github/timelapse/{groupId}: the team's commits each week
 * and its totals, for its students, its approved mentors and staff (GitHubTimelapseService.forGroup).
 * GET and PUT /api/github/timelapse/course/{course} {on}: whether the class's TV shows the slide; teachers and
 * admins only (403 NOT_ALLOWED), for a class that is set up (404 COURSE_NOT_FOUND). Off until a teacher turns it
 * on, and a Spring restart turns it off again.
 */
@RestController
@RequestMapping("/api/github/timelapse")
public class GitHubTimelapseController {

    /** The switch's body. */
    public record Switch(Boolean on) {}

    private final CallApiRestController calls;
    private final GitHubTeamRepos repos;
    private final GitHubTimelapseService timelapses;
    private final GitHubTimelapseScreens screens;

    public GitHubTimelapseController(CallApiRestController calls, GitHubTeamRepos repos, GitHubTimelapseService timelapses,
            GitHubTimelapseScreens screens) {
        this.calls = calls;
        this.repos = repos;
        this.timelapses = timelapses;
        this.screens = screens;
    }

    @GetMapping("/{groupId:\\d+}")
    public Map<String, Object> team(@PathVariable long groupId, Authentication authentication, HttpServletRequest request) {
        Person viewer = calls.signedIn(authentication, request);
        return timelapses.forGroup(repos.requireReader(viewer, groupId), Priority.ASKED);
    }

    @GetMapping("/course/{course}")
    public Map<String, Object> course(@PathVariable String course, Authentication authentication, HttpServletRequest request) {
        String name = staffCourse(course, authentication, request);
        return view(name, screens.isOn(name));
    }

    @PutMapping("/course/{course}")
    public Map<String, Object> turn(@PathVariable String course, @RequestBody Switch body, Authentication authentication,
            HttpServletRequest request) {
        String name = staffCourse(course, authentication, request);
        if (body == null || body.on() == null) {
            throw new CallException(HttpStatus.BAD_REQUEST, "BAD_REQUEST");
        }
        return view(name, screens.set(name, body.on()));
    }

    private String staffCourse(String course, Authentication authentication, HttpServletRequest request) {
        Person viewer = calls.signedIn(authentication, request);
        if (!CallRoles.isStaff(viewer)) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_ALLOWED");
        }
        return timelapses.course(course).orElseThrow(() -> new CallException(HttpStatus.NOT_FOUND, "COURSE_NOT_FOUND"));
    }

    private static Map<String, Object> view(String course, boolean on) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("course", course);
        view.put("on", on);
        return view;
    }
}
