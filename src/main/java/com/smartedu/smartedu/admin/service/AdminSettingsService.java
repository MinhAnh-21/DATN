package com.smartedu.smartedu.admin.service;

import com.smartedu.smartedu.admin.entity.SystemSetting;
import com.smartedu.smartedu.admin.repository.SystemSettingRepository;
import com.smartedu.smartedu.auth.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class AdminSettingsService {

    public static final String KEY_SYSTEM_NAME = "system_name";
    public static final String KEY_TOAST_SECONDS = "toast_auto_hide_seconds";
    public static final String KEY_MAINTENANCE_MODE = "maintenance_mode";

    private final SystemSettingRepository settingRepository;
    private final UserRepository userRepository;

    public AdminSettingsService(SystemSettingRepository settingRepository,
                                UserRepository userRepository) {
        this.settingRepository = settingRepository;
        this.userRepository = userRepository;
    }

    private String getValueOrDefault(String key, String defaultVal) {
        return settingRepository.findById(key)
                .map(SystemSetting::getSettingValue)
                .filter(v -> v != null && !v.isBlank())
                .orElse(defaultVal);
    }

    @Transactional
    private void upsertKey(String key, String value) {
        SystemSetting entity = settingRepository.findById(key)
                .orElseGet(() -> new SystemSetting(key, value));
        entity.setSettingValue(value);
        settingRepository.saveAndFlush(entity);
    }

    public Map<String, Object> getCurrentSettings() {
        String systemName = getValueOrDefault(KEY_SYSTEM_NAME, "SmartEdu");

        int seconds = 4;
        try {
            seconds = Integer.parseInt(getValueOrDefault(KEY_TOAST_SECONDS, "4").trim());
        } catch (NumberFormatException ignored) {
            seconds = 4;
        }
        if (seconds < 2) seconds = 2;
        if (seconds > 15) seconds = 15;

        String maintenance = "ON".equalsIgnoreCase(getValueOrDefault(KEY_MAINTENANCE_MODE, "OFF").trim())
                ? "ON" : "OFF";

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("systemName", systemName);
        result.put("toastAutoHideSeconds", seconds);
        result.put("maintenanceMode", maintenance);
        result.put("timezone", "Asia/Ho_Chi_Minh (UTC+7)");
        result.put("totalLogs", 0L);
        result.put("totalUsers", userRepository.count());
        return result;
    }

    @Transactional
    public Map<String, Object> saveSettings(String systemName, Integer toastAutoHideSeconds, String maintenanceMode) {
        String cleanName = (systemName == null || systemName.isBlank()) ? "SmartEdu" : systemName.trim();

        int seconds = (toastAutoHideSeconds == null) ? 4 : toastAutoHideSeconds;
        if (seconds < 2) seconds = 2;
        if (seconds > 15) seconds = 15;

        String mode = "ON".equalsIgnoreCase(maintenanceMode) ? "ON" : "OFF";

        upsertKey(KEY_SYSTEM_NAME, cleanName);
        upsertKey(KEY_TOAST_SECONDS, String.valueOf(seconds));
        upsertKey(KEY_MAINTENANCE_MODE, mode);

        return getCurrentSettings();
    }
}