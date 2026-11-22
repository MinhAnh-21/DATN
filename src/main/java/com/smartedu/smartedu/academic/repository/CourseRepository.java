package com.smartedu.smartedu.academic.repository;

import com.smartedu.smartedu.academic.entity.Course;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface CourseRepository extends JpaRepository<Course, Integer> {
    List<Course> findBySubject_IdSubject(Integer subjectId);
}