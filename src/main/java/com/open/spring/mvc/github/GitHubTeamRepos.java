package com.open.spring.mvc.github;

import java.util.Optional;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.open.spring.mvc.calls.CallException;
import com.open.spring.mvc.calls.security.CallRoles;
import com.open.spring.mvc.capstone.advice.AdviceStore;
import com.open.spring.mvc.groups.GroupsJpaRepository;
import com.open.spring.mvc.groups.MentorAccess;
import com.open.spring.mvc.person.Person;

/**
 * A capstone team's GitHub repo and who may read about it. The repo is the one the team saved for advice
 * receipts (PUT /api/advice/repo, the team room's Repo tab): the one place a team sets it. The readers are the
 * team's students, its approved mentors and staff, the same people who read the team's advice.
 */
@Component
public class GitHubTeamRepos {

    private final AdviceStore advice;
    private final GroupsJpaRepository groups;
    private final MentorAccess mentors;

    public GitHubTeamRepos(AdviceStore advice, GroupsJpaRepository groups, MentorAccess mentors) {
        this.advice = advice;
        this.groups = groups;
        this.mentors = mentors;
    }

    /** The team's repo, or none when it hasn't saved one. */
    public Optional<GitHubRepoRef> forGroup(long groupId) {
        return advice.repoOf(groupId).filter(GitHubRepoRef::isRepo).map(GitHubRepoRef::parse);
    }

    /**
     * The team's id when viewer may read about its repo: staff, an approved mentor of the team, or one of its
     * students. Otherwise 403 NOT_ON_THE_TEAM (400 GROUP_REQUIRED, 404 GROUP_NOT_FOUND for a missing team).
     */
    public long requireReader(Person viewer, Long groupId) {
        if (groupId == null) {
            throw new CallException(HttpStatus.BAD_REQUEST, "GROUP_REQUIRED");
        }
        if (groups.findById(groupId).isEmpty()) {
            throw new CallException(HttpStatus.NOT_FOUND, "GROUP_NOT_FOUND");
        }
        boolean mentorOfTeam = CallRoles.isMentor(viewer) && !mentors.refusesGroup(viewer, groupId);
        if (!CallRoles.isStaff(viewer) && !mentorOfTeam && !(CallRoles.isMinor(viewer) && isMember(viewer, groupId))) {
            throw new CallException(HttpStatus.FORBIDDEN, "NOT_ON_THE_TEAM");
        }
        return groupId;
    }

    private boolean isMember(Person person, long groupId) {
        return groups.findMembersOf(groupId).stream()
                .anyMatch(member -> member != null && person.getId().equals(member.getId()));
    }
}
