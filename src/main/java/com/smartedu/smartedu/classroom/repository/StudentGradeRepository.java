package com.smartedu.smartedu.classroom.repository;

import com.smartedu.smartedu.classroom.entity.StudentGrade;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface StudentGradeRepository extends JpaRepository<StudentGrade, Integer> {
    List<StudentGrade> findByClassroom_IdClass(Integer classId);
    List<StudentGrade> findByStudent_IdUser(Integer studentId);
}