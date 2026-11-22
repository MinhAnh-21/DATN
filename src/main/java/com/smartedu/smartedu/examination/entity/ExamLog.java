package com.smartedu.smartedu.examination.entity;

import com.smartedu.smartedu.classroom.entity.StudentSubmission;
import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "exam_logs")
public class ExamLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_log")
    private Integer idLog;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "submission_id")
    private StudentSubmission submission;

    @Column(name = "event_type", length = 45)
    private String eventType;

    @Column(name = "logged_at", insertable = false, updatable = false)
    private LocalDateTime loggedAt;

    @Column(name = "details", length = 255)
    private String details;

    public ExamLog() {
    }

    public Integer getIdLog() {
        return idLog;
    }

    public void setIdLog(Integer idLog) {
        this.idLog = idLog;
    }

    public StudentSubmission getSubmission() {
        return submission;
    }

    public void setSubmission(StudentSubmission submission) {
        this.submission = submission;
    }

    public String getEventType() {
        return eventType;
    }

    public void setEventType(String eventType) {
        this.eventType = eventType;
    }

    public LocalDateTime getLoggedAt() {
        return loggedAt;
    }

    public String getDetails() {
        return details;
    }

    public void setDetails(String details) {
        this.details = details;
    }
}