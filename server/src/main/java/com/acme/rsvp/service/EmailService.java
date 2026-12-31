package com.acme.rsvp.service;

import com.sendgrid.Method;
import com.sendgrid.Request;
import com.sendgrid.Response;
import com.sendgrid.SendGrid;
import com.sendgrid.helpers.mail.Mail;
import com.sendgrid.helpers.mail.objects.Attachments;
import com.sendgrid.helpers.mail.objects.Content;
import com.sendgrid.helpers.mail.objects.Personalization;
import com.sendgrid.helpers.mail.objects.Email;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.util.Properties;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import java.util.Base64;
import java.util.List;
import org.springframework.web.util.HtmlUtils;
import com.acme.rsvp.dto.WebinarDtos.InviteLink;

@Service
public class EmailService {
    private static final Logger log = LoggerFactory.getLogger(EmailService.class);

    @Value("${app.sendgrid.api-key:}")
    private String sendGridApiKey;

    @Value("${app.mail.from-email:noreply@example.com}")
    private String fromEmail;

    @Value("${app.mail.from-name:RSVP System}")
    private String fromName;

    // An ordinary mail server (SMTP), such as Brevo's. When it is switched on it is used instead of SendGrid.
    @Value("${app.mail.smtp.enabled:false}")
    private boolean smtpEnabled;

    @Value("${app.mail.smtp.host:}")
    private String smtpHost;

    @Value("${app.mail.smtp.port:587}")
    private int smtpPort;

    @Value("${app.mail.smtp.username:}")
    private String smtpUsername;

    @Value("${app.mail.smtp.password:}")
    private String smtpPassword;

    @Value("${app.mail.smtp.require-tls:true}")
    private boolean smtpRequireTls;

    private JavaMailSenderImpl smtp;

    @Value("${app.sendgrid.enabled:false}")
    private boolean enabled;

    public void sendPasswordResetLink(String to, String link) {
        String subject = "Password Reset Request";
        String htmlContent = buildPasswordResetEmail(link);
        String textContent = "Reset your password by visiting: " + link + "\n\nThis link will expire in 1 hour.";

        sendEmail(to, subject, htmlContent, textContent);
    }

    public void sendEmail(String to, String subject, String htmlContent, String textContent) {
        deliver(to, subject, htmlContent, textContent);
    }

    /**
     * For emails whose content must never reach the application log (for example a family's balance).
     * Sends only when email is switched on; when it is not, nothing is sent and nothing is logged.
     */
    public boolean sendPrivate(String to, String subject, String htmlContent, String textContent) {
        if (!isEnabled()) return false;
        return deliver(to, subject, htmlContent, textContent);
    }

    /**
     * As sendPrivate, with one file attached and an optional copy to a second address. Nothing about
     * the message reaches the log beyond that one was sent or failed.
     */
    public boolean sendPrivateWithAttachment(String to, String cc, String subject, String htmlContent,
            String textContent, String fileName, String fileType, byte[] file) {
        if (!isEnabled()) return false;
        return transport(to, cc, subject, htmlContent, textContent, fileName, fileType, file);
    }

    /** True only when the site can really send: an SMTP server, or SendGrid, is switched on and has its credentials. */
    public boolean isEnabled() {
        return smtpOn() || sendGridOn();
    }

    private boolean smtpOn() {
        return smtpEnabled && notBlank(smtpHost) && notBlank(smtpUsername) && notBlank(smtpPassword);
    }

    private boolean sendGridOn() {
        return enabled && notBlank(sendGridApiKey);
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    /** Returns true when the message was accepted, or when sending is disabled (logged instead); false on failure. */
    private boolean deliver(String to, String subject, String htmlContent, String textContent) {
        if (!isEnabled()) {
            log.info("Email sending disabled or not configured. Would have sent to: {}, subject: {}", to, subject);
            log.info("Email content: {}", textContent);
            return true;
        }
        boolean sent = transport(to, null, subject, htmlContent, textContent, null, null, null);
        if (sent) log.info("Email sent successfully to: {}, subject: {}", to, subject);
        return sent;
    }

    /**
     * Hands one message to whichever service is switched on: the SMTP server when there is one,
     * otherwise SendGrid. Only the fact of a failure is logged, never the message.
     */
    private boolean transport(String to, String cc, String subject, String htmlContent, String textContent,
            String fileName, String fileType, byte[] file) {
        String copy = notBlank(cc) && !cc.trim().equalsIgnoreCase(to.trim()) ? cc.trim() : null;
        return smtpOn()
            ? viaSmtp(to.trim(), copy, subject, htmlContent, textContent, fileName, fileType, file)
            : viaSendGrid(to.trim(), copy, subject, htmlContent, textContent, fileName, fileType, file);
    }

    private boolean viaSmtp(String to, String cc, String subject, String htmlContent, String textContent,
            String fileName, String fileType, byte[] file) {
        try {
            JavaMailSenderImpl sender = smtpSender();
            MimeMessage message = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(fromEmail, fromName);
            helper.setTo(to);
            if (cc != null) helper.setCc(cc);
            helper.setSubject(subject);
            helper.setText(textContent, htmlContent);
            if (file != null) helper.addAttachment(fileName, new ByteArrayResource(file), fileType);
            sender.send(message);
            return true;
        } catch (MailException | MessagingException | UnsupportedEncodingException e) {
            log.error("Failed to send an email through the SMTP server: {}", e.getClass().getSimpleName());
            return false;
        }
    }

    /** Built on first use. Short time limits, so a mail server that does not answer cannot hold up the site. */
    private synchronized JavaMailSenderImpl smtpSender() {
        if (smtp == null) {
            JavaMailSenderImpl s = new JavaMailSenderImpl();
            s.setHost(smtpHost.trim());
            s.setPort(smtpPort);
            s.setUsername(smtpUsername.trim());
            s.setPassword(smtpPassword.trim());
            Properties props = s.getJavaMailProperties();
            props.put("mail.smtp.auth", "true");
            if (smtpPort == 465) {
                props.put("mail.smtp.ssl.enable", "true");
            } else {
                props.put("mail.smtp.starttls.enable", "true");
                // The password is never sent over a connection that is not encrypted.
                props.put("mail.smtp.starttls.required", String.valueOf(smtpRequireTls));
            }
            props.put("mail.smtp.connectiontimeout", "15000");
            props.put("mail.smtp.timeout", "20000");
            props.put("mail.smtp.writetimeout", "30000");
            smtp = s;
        }
        return smtp;
    }

    private boolean viaSendGrid(String to, String cc, String subject, String htmlContent, String textContent,
            String fileName, String fileType, byte[] file) {
        Mail mail = new Mail();
        mail.setFrom(new Email(fromEmail, fromName));
        mail.setSubject(subject);
        Personalization p = new Personalization();
        p.addTo(new Email(to));
        if (cc != null) p.addCc(new Email(cc));
        mail.addPersonalization(p);
        // SendGrid requires: text/plain first, then text/html
        mail.addContent(new Content("text/plain", textContent));
        mail.addContent(new Content("text/html", htmlContent));
        if (file != null) {
            Attachments a = new Attachments();
            a.setContent(Base64.getEncoder().encodeToString(file));
            a.setType(fileType);
            a.setFilename(fileName);
            a.setDisposition("attachment");
            mail.addAttachments(a);
        }
        Request request = new Request();
        try {
            request.setMethod(Method.POST);
            request.setEndpoint("mail/send");
            request.setBody(mail.build());
            Response response = new SendGrid(sendGridApiKey).api(request);
            if (response.getStatusCode() >= 200 && response.getStatusCode() < 300) return true;
            log.error("Failed to send an email through SendGrid. Status: {}", response.getStatusCode());
            return false;
        } catch (IOException e) {
            log.error("Error sending an email through SendGrid: {}", e.getClass().getSimpleName());
            return false;
        }
    }

    private String buildPasswordResetEmail(String link) {
        // Note: %% is used to escape % in CSS (e.g., width: 100%%)
        return """
            <!DOCTYPE html>
            <html>
            <head>
                <meta charset="UTF-8">
                <meta name="viewport" content="width=device-width, initial-scale=1.0">
            </head>
            <body style="margin: 0; padding: 0; font-family: Arial, sans-serif; background-color: #f4f4f4;">
                <table role="presentation" style="width: 100%%; border-collapse: collapse;">
                    <tr>
                        <td style="padding: 40px 0;">
                            <table role="presentation" style="max-width: 600px; margin: 0 auto; background-color: #ffffff; border-radius: 8px; overflow: hidden; box-shadow: 0 2px 4px rgba(0,0,0,0.1);">
                                <!-- Header -->
                                <tr>
                                    <td style="background: linear-gradient(to right, #7c3aed, #2563eb); padding: 30px; text-align: center;">
                                        <h1 style="color: #ffffff; margin: 0; font-size: 24px;">RSVP System</h1>
                                    </td>
                                </tr>
                                <!-- Content -->
                                <tr>
                                    <td style="padding: 40px 30px;">
                                        <h2 style="color: #333333; margin: 0 0 20px 0; font-size: 20px;">Password Reset Request</h2>
                                        <p style="color: #666666; line-height: 1.6; margin: 0 0 20px 0;">
                                            We received a request to reset your password. Click the button below to create a new password:
                                        </p>
                                        <table role="presentation" style="margin: 30px 0;">
                                            <tr>
                                                <td style="border-radius: 6px; background: linear-gradient(to right, #7c3aed, #2563eb);">
                                                    <a href="%s" style="display: inline-block; padding: 14px 30px; color: #ffffff; text-decoration: none; font-weight: bold; font-size: 16px;">
                                                        Reset Password
                                                    </a>
                                                </td>
                                            </tr>
                                        </table>
                                        <p style="color: #666666; line-height: 1.6; margin: 0 0 10px 0;">
                                            This link will expire in <strong>1 hour</strong>.
                                        </p>
                                        <p style="color: #999999; font-size: 14px; line-height: 1.6; margin: 20px 0 0 0;">
                                            If you didn't request a password reset, you can safely ignore this email.
                                        </p>
                                    </td>
                                </tr>
                                <!-- Footer -->
                                <tr>
                                    <td style="background-color: #f8f8f8; padding: 20px 30px; text-align: center; border-top: 1px solid #eeeeee;">
                                        <p style="color: #999999; font-size: 12px; margin: 0;">
                                            Anjuman-e-Ezzi, Washington DC
                                        </p>
                                    </td>
                                </tr>
                            </table>
                        </td>
                    </tr>
                </table>
            </body>
            </html>
            """.formatted(link);
    }

    public boolean sendWebinarInvite(String to, String title, String hostName, String whenText,
            List<InviteLink> links) {
        // Invites carry join links: never fall through to the log-instead path.
        if (!isEnabled()) return false;
        String subject = "Your meeting link: " + title;

        StringBuilder text = new StringBuilder();
        text.append(title).append("\n");
        if (hostName != null && !hostName.isBlank()) text.append("Host: ").append(hostName).append("\n");
        text.append("When: ").append(whenText).append("\n\n");
        for (InviteLink link : links) {
            text.append(link.label()).append(": ").append(link.url()).append("\n");
        }
        text.append("\nEach link is personal. Please forward each family member their own link. ")
            .append("Links work only around the scheduled time.");

        StringBuilder html = new StringBuilder();
        html.append("<div style=\"font-family: Arial, sans-serif; max-width: 600px; margin: 0 auto;\">")
            .append("<div style=\"background: #6d28d9; padding: 24px; text-align: center;\">")
            .append("<h1 style=\"color: #ffffff; margin: 0; font-size: 22px;\">")
            .append(HtmlUtils.htmlEscape(title)).append("</h1></div>")
            .append("<div style=\"padding: 24px; color: #333333;\">");
        if (hostName != null && !hostName.isBlank()) {
            html.append("<p style=\"margin: 0 0 8px 0;\"><strong>Host:</strong> ")
                .append(HtmlUtils.htmlEscape(hostName)).append("</p>");
        }
        html.append("<p style=\"margin: 0 0 20px 0;\"><strong>When:</strong> ")
            .append(HtmlUtils.htmlEscape(whenText)).append("</p>");
        for (InviteLink link : links) {
            html.append("<p style=\"margin: 0 0 14px 0;\">")
                .append(HtmlUtils.htmlEscape(link.label())).append("<br>")
                .append("<a href=\"").append(HtmlUtils.htmlEscape(link.url()))
                .append("\" style=\"color: #2563eb; font-weight: bold;\">Join meeting</a></p>");
        }
        html.append("<p style=\"color: #666666; font-size: 13px; margin-top: 24px;\">")
            .append("Each link is personal. Please forward each family member their own link. ")
            .append("Links work only around the scheduled time.</p>")
            .append("</div><div style=\"background: #f8f8f8; padding: 16px; text-align: center; ")
            .append("color: #999999; font-size: 12px;\">Anjuman-e-Ezzi, Washington DC</div></div>");

        return deliver(to, subject, html.toString(), text.toString());
    }
}
