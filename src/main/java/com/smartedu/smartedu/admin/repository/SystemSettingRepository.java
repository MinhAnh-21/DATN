package com.smartedu.smartedu.admin.repository;

import com.smartedu.smartedu.admin.entity.SystemSetting;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SystemSettingRepository extends JpaRepository<SystemSetting, String> {
}