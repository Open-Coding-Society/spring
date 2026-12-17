package com.open.spring.mvc.calls.quiz;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CallQuizSetJpaRepository extends JpaRepository<CallQuizSetEntity, Long> {

    /** A class's sets, the latest changed first. */
    List<CallQuizSetEntity> findByCourseOrderByUpdatedAtDesc(String course);
}
