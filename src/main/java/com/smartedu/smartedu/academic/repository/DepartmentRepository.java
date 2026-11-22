package com.smartedu.smartedu.academic.repository;

import com.smartedu.smartedu.academic.entity.Department;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DepartmentRepository extends JpaRepository<Department, Integer> {
}