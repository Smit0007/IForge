package com.agentforge.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

/**
 * Email delivery service for OTP verification codes.
 * Sends real SMTP emails via {@link JavaMailSender} when {@code SMTP_HOST} is set.
 * Falls back to structured dev logging only when {@code app.otp.log-code-when-smtp-disabled=true}.
 */
@Service
public class EmailService {

    private static final Logger log = LoggerFactory.getLogger(EmailService.class);

    private final JavaMailSender mailSender;
    private final boolean logCodeInDev;
    private final String smtpHost;
    private final String fromAddress;

    @Autowired
    public EmailService(
            ObjectProvider<JavaMailSender> mailSenderProvider,
            @Value("${app.otp.log-code-when-smtp-disabled:true}") boolean logCodeInDev,
            @Value("${SMTP_HOST:}") String smtpHost,
            @Value("${app.otp.from:no-reply@agentforge.local}") String fromAddress
    ) {
        this.mailSender = mailSenderProvider != null ? mailSenderProvider.getIfAvailable() : null;
        this.logCodeInDev = logCodeInDev;
        this.smtpHost = smtpHost == null ? "" : smtpHost.trim();
        this.fromAddress = (fromAddress == null || fromAddress.isBlank())
                ? "no-reply@agentforge.local"
                : fromAddress.trim();
    }

    public EmailService(boolean logCodeInDev, String smtpHost) {
        this.mailSender = null;
        this.logCodeInDev = logCodeInDev;
        this.smtpHost = smtpHost == null ? "" : smtpHost.trim();
        this.fromAddress = "no-reply@agentforge.local";
    }

    public String sendOtpEmail(String toEmail, String code, long expiresMinutes) {
        String masked = maskEmail(toEmail);
        if (!smtpHost.isEmpty() && mailSender != null) {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(fromAddress);
            message.setTo(toEmail);
            message.setSubject("Your AgentForge verification code: " + code);
            message.setText(
                    "Your AgentForge email verification code is:\n\n"
                            + "    " + code + "\n\n"
                            + "This code expires in " + expiresMinutes + " minutes.\n"
                            + "If you did not request this code, you can safely ignore this email."
            );
            mailSender.send(message);
            log.info("OTP email sent via SMTP host={} to={} ttlMin={}", smtpHost, masked, expiresMinutes);
            return "smtp";
        }
        if (logCodeInDev) {
            log.info("DEV OTP for {} (expires in {} min): {}", toEmail, expiresMinutes, code);
            return "dev-log";
        }
        log.warn("SMTP host not configured and dev OTP logging disabled; code not logged for {}", masked);
        return "unconfigured";
    }

    static String maskEmail(String email) {
        if (email == null || !email.contains("@")) {
            return "***";
        }
        String[] parts = email.split("@", 2);
        String local = parts[0];
        String prefix = local.length() <= 2 ? local.substring(0, 1) : local.substring(0, 2);
        return prefix + "***@" + parts[1];
    }
}
