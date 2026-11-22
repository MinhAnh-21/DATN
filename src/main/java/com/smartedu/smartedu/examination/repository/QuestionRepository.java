package com.smartedu.smartedu.examination.repository;

import com.smartedu.smartedu.examination.entity.Question;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface QuestionRepository extends JpaRepository<Question, Integer> {
    List<Question> findBySubject_IdSubject(Integer subjectId);
}