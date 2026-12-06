package com.smartedu.smartedu.student.entity;

import jakarta.persistence.*;
import java.sql.Timestamp;

@Entity
@Table(name = "class_enrollments")
public class Enrollment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_enrollment")
    private Integer idEnrollment;

    @Column(name = "class_id", nullable = false)
    private Integer classId;

    @Column(name = "student_id", nullable = false)
    private Integer studentId;

    @Column(name = "enrolled_at", nullable = false)
    private Timestamp enrolledAt;

    public Integer getIdEnrollment() {
        return idEnrollment;
    }

    public void setIdEnrollment(Integer idEnrollment) {
        this.idEnrollment = idEnrollment;
    }

    public Integer getClassId() {
        return classId;
    }

    public void setClassId(Integer classId) {
        this.classId = classId;
    }

    public Integer getStudentId() {
        return studentId;
    }

    public void setStudentId(Integer studentId) {
        this.studentId = studentId;
    }

    public Timestamp getEnrolledAt() {
        return enrolledAt;
    }

    public void setEnrolledAt(Timestamp enrolledAt) {
        this.enrolledAt = enrolledAt;
    }
}