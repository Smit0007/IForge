package com.agentforge.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Email delivery service for OTP verification codes.
 * Priority:
 * 1. Brevo HTTPS REST API when {@code BREVO_API_KEY} is set (works on platforms that block outbound SMTP).
 * 2. SMTP via {@link JavaMailSender} when {@code SMTP_HOST} is set.
 * 3. Structured dev logging only when {@code app.otp.log-code-when-smtp-disabled=true}.
 */
@Service
public class EmailService {

    private static final Logger log = LoggerFactory.getLogger(EmailService.class);
    private static final URI BREVO_API_URI = URI.create("https://api.brevo.com/v3/smtp/email");
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final JavaMailSender mailSender;
    private final boolean logCodeInDev;
    private final String smtpHost;
    private final String fromAddress;
    private final String brevoApiKey;
    private final HttpClient httpClient;

    @Autowired
    public EmailService(
            ObjectProvider<JavaMailSender> mailSenderProvider,
            @Value("${app.otp.log-code-when-smtp-disabled:true}") boolean logCodeInDev,
            @Value("${SMTP_HOST:}") String smtpHost,
            @Value("${app.otp.from:no-reply@agentforge.local}") String fromAddress,
            @Value("${BREVO_API_KEY:}") String brevoApiKey
    ) {
        this.mailSender = mailSenderProvider != null ? mailSenderProvider.getIfAvailable() : null;
        this.logCodeInDev = logCodeInDev;
        this.smtpHost = smtpHost == null ? "" : smtpHost.trim();
        this.fromAddress = (fromAddress == null || fromAddress.isBlank())
                ? "no-reply@agentforge.local"
                : fromAddress.trim();
        this.brevoApiKey = brevoApiKey == null ? "" : brevoApiKey.trim();
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    public EmailService(boolean logCodeInDev, String smtpHost) {
        this.mailSender = null;
        this.logCodeInDev = logCodeInDev;
        this.smtpHost = smtpHost == null ? "" : smtpHost.trim();
        this.fromAddress = "no-reply@agentforge.local";
        this.brevoApiKey = "";
        this.httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    public String sendOtpEmail(String toEmail, String code, long expiresMinutes) {
        String masked = maskEmail(toEmail);
        String subject = "Your AgentForge verification code: " + code;
        String textBody = "Your AgentForge email verification code is:\n\n"
                + "    " + code + "\n\n"
                + "This code expires in " + expiresMinutes + " minutes.\n"
                + "If you did not request this code, you can safely ignore this email.";

        if (!brevoApiKey.isEmpty()) {
            sendViaBrevoApi(toEmail, subject, textBody);
            log.info("OTP email sent via Brevo HTTPS API to={} ttlMin={}", masked, expiresMinutes);
            return "brevo-api";
        }
        if (!smtpHost.isEmpty() && mailSender != null) {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(fromAddress);
            message.setTo(toEmail);
            message.setSubject(subject);
            message.setText(textBody);
            mailSender.send(message);
            log.info("OTP email sent via SMTP host={} to={} ttlMin={}", smtpHost, masked, expiresMinutes);
            return "smtp";
        }
        if (logCodeInDev) {
            log.info("DEV OTP for {} (expires in {} min): {}", toEmail, expiresMinutes, code);
            return "dev-log";
        }
        log.warn("SMTP host and BREVO_API_KEY not configured and dev OTP logging disabled; code not logged for {}", masked);
        return "unconfigured";
    }

    private void sendViaBrevoApi(String toEmail, String subject, String textBody) {
        try {
            Map<String, Object> payload = Map.of(
                    "sender", Map.of("email", fromAddress, "name", "IForge"),
                    "to", List.of(Map.of("email", toEmail)),
                    "subject", subject,
                    "textContent", textBody
            );
            String body = OBJECT_MAPPER.writeValueAsString(payload);
            HttpRequest request = HttpRequest.newBuilder(BREVO_API_URI)
                    .timeout(Duration.ofSeconds(15))
                    .header("accept", "application/json")
                    .header("content-type", "application/json")
                    .header("api-key", brevoApiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("Brevo API returned HTTP " + response.statusCode() + ": " + response.body());
            }
        } catch (RuntimeException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to send OTP email via Brevo HTTPS API", ex);
        }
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
