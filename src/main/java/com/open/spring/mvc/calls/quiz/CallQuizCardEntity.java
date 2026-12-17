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

/** One paper answer card in a class: its number and the student who holds it. Table: CallQuizCardTableInitializer. */
@Entity
@Table(name = "call_quiz_card")
@Getter
@Setter
@NoArgsConstructor
public class CallQuizCardEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(length = 16, nullable = false)
    private String course;

    @Column(nullable = false)
    private int cardNumber;

    @Column(length = 255, nullable = false)
    private String studentUid;

    @Column(nullable = false)
    private Instant createdAt;
}
