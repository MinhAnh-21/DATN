package com.smartedu.smartedu.examination.repository;

import com.smartedu.smartedu.examination.entity.Assessment;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface AssessmentRepository extends JpaRepository<Assessment, Integer> {
    List<Assessment> findByClassroom_IdClass(Integer classId);
}