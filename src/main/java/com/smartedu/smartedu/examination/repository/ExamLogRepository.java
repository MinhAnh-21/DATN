package com.smartedu.smartedu.examination.repository;

import com.smartedu.smartedu.examination.entity.ExamLog;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface ExamLogRepository extends JpaRepository<ExamLog, Integer> {
    List<ExamLog> findBySubmission_IdSubmission(Integer submissionId);
}