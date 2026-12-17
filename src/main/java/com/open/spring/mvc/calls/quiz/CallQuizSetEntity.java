package com.open.spring.mvc.calls.quiz;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * A quiz set for one class: its questions as JSON (CallQuizSets.Question), and whether it is a draft, a
 * student's proposal, or approved for the TV. The table comes from CallQuizSetTableInitializer.
 */
@Entity
@Table(name = "call_quiz_set")
@Getter
@Setter
@NoArgsConstructor
public class CallQuizSetEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 255, nullable = false)
    private String ownerUid;

    @Column(length = 16, nullable = false)
    private String course;

    @Column(length = 80, nullable = false)
    private String title;

    /** The questions as JSON text. */
    @Column(nullable = false)
    private String questions;

    /** DRAFT, PROPOSED or APPROVED. */
    @Column(length = 16, nullable = false)
    private String status;

    @Column(length = 255)
    private String approvedByUid;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;
}
