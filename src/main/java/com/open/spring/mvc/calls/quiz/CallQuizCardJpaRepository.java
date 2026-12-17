package com.open.spring.mvc.calls.quiz;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface CallQuizCardJpaRepository extends JpaRepository<CallQuizCardEntity, Long> {

    List<CallQuizCardEntity> findByCourseOrderByCardNumberAsc(String course);

    /** Every card of a class, before a new list replaces them. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("DELETE FROM CallQuizCardEntity c WHERE c.course = :course")
    int deleteByCourse(@Param("course") String course);
}
