package com.smartedu.smartedu.classroom.entity;

import com.smartedu.smartedu.auth.entity.User;
import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "student_submissions")
public class StudentSubmission {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_submission")
    private Integer idSubmission;

    @Column(name = "assessment_id")
    private Integer assessmentId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "student_id")
    private User student;

    @Column(name = "file_url", length = 255)
    private String fileUrl;

    @Column(name = "answers_content", columnDefinition = "TEXT")
    private String answersContent;

    @Column(name = "submitted_at", insertable = false, updatable = false)
    private LocalDateTime submittedAt;

    @Column(name = "status", length = 50)
    private String status;

    @Column(name = "violation_count")
    private Integer violationCount;

    public StudentSubmission() {
    }

    public Integer getIdSubmission() {
        return idSubmission;
    }

    public void setIdSubmission(Integer idSubmission) {
        this.idSubmission = idSubmission;
    }

    public Integer getAssessmentId() {
        return assessmentId;
    }

    public void setAssessmentId(Integer assessmentId) {
        this.assessmentId = assessmentId;
    }

    public User getStudent() {
        return student;
    }

    public void setStudent(User student) {
        this.student = student;
    }

    public String getFileUrl() {
        return fileUrl;
    }

    public void setFileUrl(String fileUrl) {
        this.fileUrl = fileUrl;
    }

    public String getAnswersContent() {
        return answersContent;
    }

    public void setAnswersContent(String answersContent) {
        this.answersContent = answersContent;
    }

    public LocalDateTime getSubmittedAt() {
        return submittedAt;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Integer getViolationCount() {
        return violationCount;
    }

    public void setViolationCount(Integer violationCount) {
        this.violationCount = violationCount;
    }
}