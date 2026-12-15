package com.smartedu.smartedu.teacher.controller;

import com.smartedu.smartedu.teacher.repository.AssignmentRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Component;

@Component
public class TeacherExamQuestionController {

    private final AssignmentRepository assignmentRepository;

    @PersistenceContext
    private EntityManager entityManager;

    public TeacherExamQuestionController(AssignmentRepository assignmentRepository) {
        this.assignmentRepository = assignmentRepository;
    }

    public AssignmentRepository getAssignmentRepository() {
        return assignmentRepository;
    }

    public EntityManager getEntityManager() {
        return entityManager;
    }
}