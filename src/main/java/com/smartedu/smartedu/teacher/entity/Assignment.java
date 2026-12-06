package com.smartedu.smartedu.teacher.entity;

import jakarta.persistence.*;
import java.io.Serializable;
import java.sql.Timestamp;
import java.util.Objects;

@Entity
@Table(name = "class_subject_teachers")
@IdClass(Assignment.AssignmentId.class)
public class Assignment {

    @Id
    @Column(name = "class_id", nullable = false)
    private Integer classId;

    @Id
    @Column(name = "subject_id", nullable = false)
    private Integer subjectId;

    @Id
    @Column(name = "teacher_id", nullable = false)
    private Integer teacherId;

    @Column(name = "created_seq", nullable = false)
    private Long createdSeq;

    @Column(name = "created_at")
    private Timestamp createdAt;

    public Integer getClassId() {
        return classId;
    }

    public void setClassId(Integer classId) {
        this.classId = classId;
    }

    public Integer getSubjectId() {
        return subjectId;
    }

    public void setSubjectId(Integer subjectId) {
        this.subjectId = subjectId;
    }

    public Integer getTeacherId() {
        return teacherId;
    }

    public void setTeacherId(Integer teacherId) {
        this.teacherId = teacherId;
    }

    public Long getCreatedSeq() {
        return createdSeq;
    }

    public void setCreatedSeq(Long createdSeq) {
        this.createdSeq = createdSeq;
    }

    public Timestamp getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Timestamp createdAt) {
        this.createdAt = createdAt;
    }

    public static class AssignmentId implements Serializable {
        private Integer classId;
        private Integer subjectId;
        private Integer teacherId;

        public AssignmentId() {
        }

        public AssignmentId(Integer classId, Integer subjectId, Integer teacherId) {
            this.classId = classId;
            this.subjectId = subjectId;
            this.teacherId = teacherId;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof AssignmentId that)) return false;
            return Objects.equals(classId, that.classId)
                    && Objects.equals(subjectId, that.subjectId)
                    && Objects.equals(teacherId, that.teacherId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(classId, subjectId, teacherId);
        }
    }
}