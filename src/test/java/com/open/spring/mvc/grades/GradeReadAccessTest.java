package com.open.spring.mvc.grades;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.test.util.ReflectionTestUtils;

import com.open.spring.mvc.person.Person;
import com.open.spring.mvc.person.PersonJpaRepository;

/**
 * The GET routes under /api/grades are open to every signed-in account. They used to return
 * every student's scores and teacher comments to any student; a student now reads only their
 * own, and teachers and admins still read everyone's.
 */
class GradeReadAccessTest {

    private GradeController controller;

    private final UserDetails ada = User.withUsername("ada").password("x").authorities("ROLE_USER", "ROLE_STUDENT").build();
    private final UserDetails teacher = User.withUsername("tess").password("x").authorities("ROLE_USER", "ROLE_TEACHER").build();

    private static Person person(String uid, long gradeId, String assignment, double score) {
        Person p = new Person();
        p.setUid(uid);
        Map<String, Object> grade = new HashMap<>();
        grade.put("id", gradeId);
        grade.put("uid", uid);
        grade.put("assignment", assignment);
        grade.put("score", score);
        grade.put("teacherComments", "private note for " + uid);
        List<Map<String, Object>> grades = new ArrayList<>();
        grades.add(grade);
        p.setGradesJson(grades);
        return p;
    }

    @BeforeEach
    void setUp() {
        Person adaPerson = person("ada", 1L, "hw1", 0.9);
        Person bobPerson = person("bob", 2L, "hw1", 0.4);
        PersonJpaRepository people = mock(PersonJpaRepository.class);
        when(people.findAll()).thenReturn(List.of(adaPerson, bobPerson));
        when(people.findByUid("ada")).thenReturn(adaPerson);
        when(people.findByUid("bob")).thenReturn(bobPerson);
        controller = new GradeController();
        ReflectionTestUtils.setField(controller, "personRepository", people);
    }

    private static List<String> owners(List<Grade> grades) {
        return grades.stream().map(Grade::getUid).toList();
    }

    @Test
    void aStudentListsOnlyTheirOwnGrades() {
        assertEquals(List.of("ada"), owners(controller.getAllGrades(ada)));
        assertEquals(List.of("ada"), owners(controller.getGradesByAssignment(ada, "hw1")));
    }

    @Test
    void aStudentCannotReadAnotherStudentsGrades() {
        assertTrue(controller.getGradesByStudent(ada, "bob").isEmpty());
        assertEquals(HttpStatus.NOT_FOUND, controller.getGradeById(ada, 2L).getStatusCode());
    }

    @Test
    void aStudentStillReadsTheirOwnGrade() {
        assertEquals(List.of("ada"), owners(controller.getGradesByStudent(ada, "ada")));
        assertEquals(HttpStatus.OK, controller.getGradeById(ada, 1L).getStatusCode());
    }

    @Test
    void aTeacherReadsEveryonesGrades() {
        assertEquals(List.of("ada", "bob"), owners(controller.getAllGrades(teacher)));
        assertEquals(List.of("ada", "bob"), owners(controller.getGradesByAssignment(teacher, "hw1")));
        assertEquals(List.of("bob"), owners(controller.getGradesByStudent(teacher, "bob")));
        assertEquals(HttpStatus.OK, controller.getGradeById(teacher, 2L).getStatusCode());
    }

    @Test
    void signedOutGetsNothing() {
        assertTrue(controller.getAllGrades(null).isEmpty());
        assertTrue(controller.getGradesByStudent(null, "ada").isEmpty());
    }
}
