package com.smartedu.smartedu.classroom.repository;

import com.smartedu.smartedu.classroom.entity.Classroom;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface ClassroomRepository extends JpaRepository<Classroom, Integer> {
    List<Classroom> findByCourse_IdCourse(Integer courseId);
    List<Classroom> findByTeacher_IdUser(Integer teacherId);
}