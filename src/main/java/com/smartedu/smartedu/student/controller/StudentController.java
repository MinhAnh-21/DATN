package com.smartedu.smartedu.student.controller;

import com.smartedu.smartedu.student.repository.EnrollmentRepository;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.security.Principal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Controller
@RequestMapping("/student")
public class StudentController {

    private final EnrollmentRepository enrollmentRepository;

    public StudentController(EnrollmentRepository enrollmentRepository) {
        this.enrollmentRepository = enrollmentRepository;
    }

    @GetMapping({"", "/", "/dashboard"})
    public String dashboard(Model model, Principal principal) {
        String loginName = (principal != null && principal.getName() != null)
                ? principal.getName()
                : "student";

        Integer studentId = null;
        String fullName = loginName;

        List<Object[]> userRows = enrollmentRepository.findUserRowByLogin(loginName);
        if (userRows != null && !userRows.isEmpty()) {
            Object[] u = userRows.get(0);
            if (u.length > 0 && u[0] != null) {
                studentId = ((Number) u[0]).intValue();
            }
            if (u.length > 2 && u[2] != null && !String.valueOf(u[2]).trim().isEmpty()) {
                fullName = String.valueOf(u[2]);
            }
        }

        String initial = fullName.trim().isEmpty()
                ? "S"
                : fullName.trim().substring(0, 1).toUpperCase(Locale.ROOT);

        var enrolledClasses = new ArrayList<>();
        var uniqueClassIds = new HashSet<Integer>();

        if (studentId != null) {
            List<Object[]> rows = enrollmentRepository.findEnrolledClassesByStudentId(studentId);
            for (Object[] r : rows) {
                Integer classId = r[0] != null ? ((Number) r[0]).intValue() : null;
                String className = r[1] != null ? String.valueOf(r[1]) : "-";
                String startDate = r[2] != null ? String.valueOf(r[2]) : "-";
                String endDate = r[3] != null ? String.valueOf(r[3]) : "-";
                String courseName = r[4] != null ? String.valueOf(r[4]) : "-";
                String teacherName = r[5] != null ? String.valueOf(r[5]) : "-";
                String enrolledAt = r[6] != null ? String.valueOf(r[6]) : "-";

                if (classId != null) {
                    uniqueClassIds.add(classId);
                }

                var item = new LinkedHashMap<String, Object>();
                item.put("classId", classId);
                item.put("className", className);
                item.put("courseName", courseName);
                item.put("teacherName", teacherName);
                item.put("period", startDate + " - " + endDate);
                item.put("enrolledAt", enrolledAt);
                enrolledClasses.add(item);
            }
        }

        int classCount = uniqueClassIds.size();
        int assessmentCount = 0;
        int submissionCount = 0;
        String avgScoreText = "-";

        if (studentId != null) {
            if (!uniqueClassIds.isEmpty()) {
                Set<Integer> classIdSet = uniqueClassIds;
                Integer asmTotal = enrollmentRepository.countAssessmentsInClasses(classIdSet);
                assessmentCount = asmTotal != null ? asmTotal : 0;
            }
            Integer subTotal = enrollmentRepository.countSubmissionsByStudent(studentId);
            submissionCount = subTotal != null ? subTotal : 0;

            Double avgScore = enrollmentRepository.findAverageScoreByStudent(studentId);
            if (avgScore != null) {
                avgScoreText = String.format(Locale.ROOT, "%.2f", avgScore);
            }
        }

        model.addAttribute("currentUser", loginName);
        model.addAttribute("currentUserFullName", fullName);
        model.addAttribute("currentUserRole", "STUDENT");
        model.addAttribute("currentUserRoleLabel", "Học sinh");
        model.addAttribute("currentUserAvatarInitial", initial);
        model.addAttribute("classCount", classCount);
        model.addAttribute("assessmentCount", assessmentCount);
        model.addAttribute("submissionCount", submissionCount);
        model.addAttribute("avgScoreText", avgScoreText);
        model.addAttribute("enrolledClasses", enrolledClasses);
        model.addAttribute("headerNotifications", Collections.emptyList());
        model.addAttribute("unreadNotificationsCount", 0);

        return "student/dashboard";
    }
}