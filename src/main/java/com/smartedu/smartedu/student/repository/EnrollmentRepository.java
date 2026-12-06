package com.smartedu.smartedu.student.repository;

import com.smartedu.smartedu.student.entity.Enrollment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Set;

@Repository
public interface EnrollmentRepository extends JpaRepository<Enrollment, Integer> {

    @Query(
            value = "SELECT id_user, username, full_name, email "
                    + "FROM users "
                    + "WHERE username = :login OR email = :login "
                    + "LIMIT 1",
            nativeQuery = true
    )
    List<Object[]> findUserRowByLogin(@Param("login") String login);

    @Query(
            value = "SELECT "
                    + "c.id_class, "
                    + "c.class_name, "
                    + "c.start_date, "
                    + "c.end_date, "
                    + "co.course_name, "
                    + "u.full_name AS teacherName, "
                    + "ce.enrolled_at "
                    + "FROM class_enrollments ce "
                    + "JOIN classes c ON c.id_class = ce.class_id "
                    + "LEFT JOIN courses co ON co.id_course = c.course_id "
                    + "LEFT JOIN users u ON u.id_user = c.teacher_id "
                    + "WHERE ce.student_id = :studentId "
                    + "ORDER BY ce.enrolled_at DESC, c.id_class DESC",
            nativeQuery = true
    )
    List<Object[]> findEnrolledClassesByStudentId(@Param("studentId") Integer studentId);

    @Query(
            value = "SELECT COUNT(*) "
                    + "FROM assessments "
                    + "WHERE class_id IN (:classIds)",
            nativeQuery = true
    )
    Integer countAssessmentsInClasses(@Param("classIds") Set<Integer> classIds);

    @Query(
            value = "SELECT COUNT(*) "
                    + "FROM student_submissions "
                    + "WHERE student_id = :studentId",
            nativeQuery = true
    )
    Integer countSubmissionsByStudent(@Param("studentId") Integer studentId);

    @Query(
            value = "SELECT AVG(score_value) "
                    + "FROM student_grades "
                    + "WHERE student_id = :studentId",
            nativeQuery = true
    )
    Double findAverageScoreByStudent(@Param("studentId") Integer studentId);
}