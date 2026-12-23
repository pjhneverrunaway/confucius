package com.pjh.confucius.auth.service;

import lombok.RequiredArgsConstructor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/** 004-auth research.md §9 — Gmail SMTP via JavaMailSender; GreenMail stands in for it in tests. */
@Component
@RequiredArgsConstructor
public class VerificationMailSender {

    private final JavaMailSender mailSender;

    public void sendVerificationCode(String toEmail, String code) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setTo(toEmail);
        message.setSubject("Your Confucius verification code");
        message.setText("Your verification code is: " + code + "\n\nThis code expires in 15 minutes.");
        mailSender.send(message);
    }
}
