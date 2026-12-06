package com.smartedu.smartedu.teacher.repository;

import com.smartedu.smartedu.teacher.entity.Assignment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Set;

@Repository
public interface AssignmentRepository extends JpaRepository<Assignment, Assignment.AssignmentId> {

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
                    + "(SELECT COUNT(*) FROM class_enrollments ce WHERE ce.class_id = c.id_class) "
                    + "FROM classes c "
                    + "LEFT JOIN courses co ON co.id_course = c.course_id "
                    + "WHERE c.teacher_id = :teacherId "
                    + "ORDER BY c.id_class DESC",
            nativeQuery = true
    )
    List<Object[]> findHomeroomClassesByTeacherId(@Param("teacherId") Integer teacherId);

    @Query(
            value = "SELECT "
                    + "c.id_class, "
                    + "c.class_name, "
                    + "s.id_subject, "
                    + "s.subject_name, "
                    + "co.course_name, "
                    + "c.start_date, "
                    + "c.end_date "
                    + "FROM class_subject_teachers cst "
                    + "JOIN classes c ON c.id_class = cst.class_id "
                    + "JOIN subjects s ON s.id_subject = cst.subject_id "
                    + "LEFT JOIN courses co ON co.id_course = c.course_id "
                    + "WHERE cst.teacher_id = :teacherId "
                    + "ORDER BY cst.created_at DESC, c.id_class DESC, s.id_subject ASC",
            nativeQuery = true
    )
    List<Object[]> findAssignedSubjectsByTeacherId(@Param("teacherId") Integer teacherId);

    @Query(
            value = "SELECT COUNT(*) "
                    + "FROM classes "
                    + "WHERE teacher_id = :teacherId",
            nativeQuery = true
    )
    Integer countHomeroomClassesByTeacher(@Param("teacherId") Integer teacherId);

    @Query(
            value = "SELECT COUNT(DISTINCT subject_id) "
                    + "FROM class_subject_teachers "
                    + "WHERE teacher_id = :teacherId",
            nativeQuery = true
    )
    Integer countAssignedSubjectsByTeacher(@Param("teacherId") Integer teacherId);

    @Query(
            value = "SELECT COUNT(*) "
                    + "FROM assessments "
                    + "WHERE created_by = :teacherId "
                    + "   OR class_id IN (SELECT id_class FROM classes WHERE teacher_id = :teacherId) "
                    + "   OR class_id IN (SELECT class_id FROM class_subject_teachers WHERE teacher_id = :teacherId)",
            nativeQuery = true
    )
    Integer countAssessmentsForTeacher(@Param("teacherId") Integer teacherId);

    @Query(
            value = "SELECT "
                    + "u.id_user, "
                    + "u.username, "
                    + "u.full_name, "
                    + "u.email, "
                    + "u.phone, "
                    + "ce.enrolled_at "
                    + "FROM class_enrollments ce "
                    + "JOIN users u ON u.id_user = ce.student_id "
                    + "WHERE ce.class_id = :classId "
                    + "ORDER BY u.full_name ASC, u.id_user ASC",
            nativeQuery = true
    )
    List<Object[]> findStudentsByClassId(@Param("classId") Integer classId);

    @Query(
            value = "SELECT "
                    + "a.id_assessment, "
                    + "a.assessment_title, "
                    + "a.assessment_type, "
                    + "a.duration_minutes, "
                    + "a.due_date, "
                    + "c.class_name, "
                    + "(SELECT COUNT(*) FROM student_submissions ss WHERE ss.assessment_id = a.id_assessment), "
                    + "(SELECT ROUND(AVG(sg.score_value), 2) FROM student_grades sg "
                    + " JOIN student_submissions ss2 ON ss2.id_submission = sg.submission_id "
                    + " WHERE ss2.assessment_id = a.id_assessment) "
                    + "FROM assessments a "
                    + "LEFT JOIN classes c ON c.id_class = a.class_id "
                    + "WHERE a.created_by = :teacherId "
                    + "   OR a.class_id IN (:classIds) "
                    + "ORDER BY a.due_date DESC, a.id_assessment DESC",
            nativeQuery = true
    )
    List<Object[]> findAssessmentsByTeacherAndClasses(@Param("teacherId") Integer teacherId,
                                                      @Param("classIds") Set<Integer> classIds);

    @Query(
            value = "SELECT "
                    + "a.id_assessment, "
                    + "a.assessment_title, "
                    + "a.assessment_type, "
                    + "a.duration_minutes, "
                    + "a.due_date, "
                    + "c.class_name, "
                    + "(SELECT COUNT(*) FROM student_submissions ss WHERE ss.assessment_id = a.id_assessment), "
                    + "(SELECT ROUND(AVG(sg.score_value), 2) FROM student_grades sg "
                    + " JOIN student_submissions ss2 ON ss2.id_submission = sg.submission_id "
                    + " WHERE ss2.assessment_id = a.id_assessment) "
                    + "FROM assessments a "
                    + "LEFT JOIN classes c ON c.id_class = a.class_id "
                    + "WHERE a.created_by = :teacherId "
                    + "ORDER BY a.due_date DESC, a.id_assessment DESC",
            nativeQuery = true
    )
    List<Object[]> findAssessmentsByTeacherOnly(@Param("teacherId") Integer teacherId);

    @Query(
            value = "SELECT "
                    + "q.id_question, "
                    + "q.content, "
                    + "q.question_type, "
                    + "q.difficulty_level, "
                    + "q.correct_answer, "
                    + "s.subject_name "
                    + "FROM questions q "
                    + "LEFT JOIN subjects s ON s.id_subject = q.subject_id "
                    + "WHERE q.created_by = :teacherId "
                    + "   OR q.subject_id IN (SELECT DISTINCT subject_id FROM class_subject_teachers WHERE teacher_id = :teacherId) "
                    + "   OR q.subject_id IN (SELECT DISTINCT subject_id FROM teacher_subjects WHERE teacher_id = :teacherId) "
                    + "ORDER BY q.id_question DESC",
            nativeQuery = true
    )
    List<Object[]> findQuestionsForTeacher(@Param("teacherId") Integer teacherId);
}