package com.smartedu.smartedu.auth.service;

import com.smartedu.smartedu.auth.entity.Role;
import com.smartedu.smartedu.auth.entity.User;
import com.smartedu.smartedu.auth.repository.RoleRepository;
import com.smartedu.smartedu.auth.repository.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;

@Service
public class AuthService {

    private static final String DEFAULT_ROLE = "STUDENT";
    private static final Set<String> ALLOWED_SELF_REGISTER_ROLES = Set.of("STUDENT", "TEACHER");

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;

    public AuthService(UserRepository userRepository,
                       RoleRepository roleRepository,
                       PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public void register(String username, String rawPassword, String fullName, String email, String phone, String gender) {
        register(username, rawPassword, fullName, email, phone, gender, DEFAULT_ROLE);
    }

    @Transactional
    public void register(String username,
                         String rawPassword,
                         String fullName,
                         String email,
                         String phone,
                         String gender,
                         String roleType) {
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("Tên đăng nhập không được để trống!");
        }
        if (rawPassword == null || rawPassword.isBlank()) {
            throw new IllegalArgumentException("Mật khẩu không được để trống!");
        }

        String cleanUsername = username.trim();
        String cleanEmail = (email != null && !email.isBlank()) ? email.trim().toLowerCase() : null;

        if (userRepository.existsByUsername(cleanUsername)) {
            throw new IllegalArgumentException("Tên đăng nhập đã tồn tại trong hệ thống!");
        }
        if (cleanEmail == null || !cleanEmail.matches("^[A-Za-z0-9._%+-]+@gmail\\.com$")) {
            throw new IllegalArgumentException("Email phải có định dạng @gmail.com!");
        }
        if (userRepository.existsByEmail(cleanEmail) || (email != null && userRepository.existsByEmail(email.trim()))) {
            throw new IllegalArgumentException("Email đã được sử dụng!");
        }
        if (rawPassword.length() < 6
                || !rawPassword.matches(".*[A-Z].*")
                || !rawPassword.matches(".*[^A-Za-z0-9].*")) {
            throw new IllegalArgumentException("Mật khẩu phải có ít nhất 6 ký tự, gồm ít nhất 1 chữ hoa và 1 ký tự đặc biệt!");
        }

        String targetRoleName = DEFAULT_ROLE;
        if (roleType != null && !roleType.isBlank()) {
            String normalizedRole = roleType.trim().toUpperCase();
            if (ALLOWED_SELF_REGISTER_ROLES.contains(normalizedRole)) {
                targetRoleName = normalizedRole;
            }
        }

        final String resolvedRoleName = targetRoleName;
        Role role = roleRepository.findByRoleName(resolvedRoleName)
                .orElseThrow(() -> new IllegalStateException("Không tìm thấy vai trò " + resolvedRoleName + " trong hệ thống!"));

        User user = new User();
        user.setUsername(cleanUsername);
        user.setPassword(passwordEncoder.encode(rawPassword));
        user.setFullName(fullName != null ? fullName.trim() : "");
        user.setEmail(cleanEmail);
        user.setPhone(phone != null && !phone.isBlank() ? phone.trim() : null);
        user.setGender(gender != null && !gender.isBlank() ? gender.trim() : "Khác");
        user.setAvatar("default.png");
        user.setStatus((byte) 1);
        user.getRoles().add(role);

        userRepository.save(user);
    }
}