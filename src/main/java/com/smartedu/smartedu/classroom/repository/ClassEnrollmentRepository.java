package com.smartedu.smartedu.classroom.repository;

import com.smartedu.smartedu.classroom.entity.ClassEnrollment;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface ClassEnrollmentRepository extends JpaRepository<ClassEnrollment, Integer> {
    List<ClassEnrollment> findByClassroom_IdClass(Integer classId);
    List<ClassEnrollment> findByStudent_IdUser(Integer studentId);
}