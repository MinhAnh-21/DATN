package com.smartedu.smartedu.classroom.repository;

import com.smartedu.smartedu.classroom.entity.StudentSubmission;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface StudentSubmissionRepository extends JpaRepository<StudentSubmission, Integer> {
    List<StudentSubmission> findByAssessmentId(Integer assessmentId);
    List<StudentSubmission> findByStudent_IdUser(Integer studentId);
}