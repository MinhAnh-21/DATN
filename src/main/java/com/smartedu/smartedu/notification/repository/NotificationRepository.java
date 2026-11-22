package com.smartedu.smartedu.notification.repository;

import com.smartedu.smartedu.notification.entity.Notification;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface NotificationRepository extends JpaRepository<Notification, Integer> {
    List<Notification> findByUser_IdUserOrderByCreatedAtDesc(Integer userId);
    List<Notification> findByUser_IdUserAndIsRead(Integer userId, Byte isRead);
}