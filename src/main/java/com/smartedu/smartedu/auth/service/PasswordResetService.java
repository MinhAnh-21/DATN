package com.smartedu.smartedu.auth.service;

import com.smartedu.smartedu.auth.entity.PasswordResetToken;
import com.smartedu.smartedu.auth.entity.User;
import com.smartedu.smartedu.auth.repository.PasswordResetTokenRepository;
import com.smartedu.smartedu.auth.repository.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

@Service
public class PasswordResetService {

    private static final long EXPIRATION_MINUTES = 15;

    private final UserRepository userRepository;
    private final PasswordResetTokenRepository tokenRepository;
    private final JavaMailSender mailSender;
    private final PasswordEncoder passwordEncoder;

    @Value("${app.base-url:http://localhost:8080}")
    private String baseUrl;

    @Value("${spring.mail.username:}")
    private String fromEmail;

    public PasswordResetService(UserRepository userRepository,
                                PasswordResetTokenRepository tokenRepository,
                                JavaMailSender mailSender,
                                PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.tokenRepository = tokenRepository;
        this.mailSender = mailSender;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public void requestPasswordReset(String email) {
        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("Vui lòng nhập địa chỉ email.");
        }

        String normalizedEmail = email.trim().toLowerCase();
        Optional<User> userOpt = userRepository.findByEmail(normalizedEmail);
        if (userOpt.isEmpty()) {
            userOpt = userRepository.findByEmail(email.trim());
        }

        if (userOpt.isEmpty()) {
            return;
        }

        User user = userOpt.get();
        tokenRepository.deleteByUser(user);

        String tokenValue = UUID.randomUUID().toString();
        LocalDateTime expiresAt = LocalDateTime.now().plusMinutes(EXPIRATION_MINUTES);

        PasswordResetToken resetToken = new PasswordResetToken(tokenValue, user, expiresAt, false);
        tokenRepository.save(resetToken);

        String resetLink = baseUrl + "/reset-password?token=" + tokenValue;

        SimpleMailMessage message = new SimpleMailMessage();
        if (fromEmail != null && !fromEmail.isBlank()) {
            message.setFrom(fromEmail);
        }
        message.setTo(user.getEmail());
        message.setSubject("SmartEdu - Đặt lại mật khẩu");
        message.setText(
                "Xin chào " + (user.getFullName() != null && !user.getFullName().isBlank() ? user.getFullName() : user.getUsername()) + ",\n\n"
                        + "Chúng tôi nhận được yêu cầu đặt lại mật khẩu cho tài khoản SmartEdu của bạn.\n"
                        + "Vui lòng nhấn vào liên kết dưới đây để đổi mật khẩu (có hiệu lực trong " + EXPIRATION_MINUTES + " phút):\n"
                        + resetLink + "\n\n"
                        + "Nếu bạn không thực hiện yêu cầu này, hãy bỏ qua email này."
        );

        mailSender.send(message);
    }

    public boolean isValidToken(String token) {
        return findValidToken(token).isPresent();
    }

    @Transactional
    public void resetPassword(String token, String newPassword, String confirmPassword) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("Liên kết đặt lại mật khẩu không hợp lệ.");
        }
        if (newPassword == null || newPassword.isBlank()) {
            throw new IllegalArgumentException("Vui lòng nhập mật khẩu mới.");
        }
        if (newPassword.length() < 6) {
            throw new IllegalArgumentException("Mật khẩu mới phải có ít nhất 6 ký tự.");
        }
        if (!newPassword.equals(confirmPassword)) {
            throw new IllegalArgumentException("Mật khẩu nhập lại không khớp.");
        }

        PasswordResetToken resetToken = findValidToken(token)
                .orElseThrow(() -> new IllegalArgumentException("Liên kết đặt lại mật khẩu không hợp lệ hoặc đã hết hạn."));

        User user = resetToken.getUser();
        user.setPassword(passwordEncoder.encode(newPassword));
        userRepository.save(user);

        resetToken.setUsed(true);
        tokenRepository.save(resetToken);
    }

    private Optional<PasswordResetToken> findValidToken(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        return tokenRepository.findByToken(token.trim())
                .filter(t -> !t.isUsed())
                .filter(t -> t.getExpiresAt() != null && LocalDateTime.now().isBefore(t.getExpiresAt()));
    }
}