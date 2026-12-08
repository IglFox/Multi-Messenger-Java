package ru.net.messenger.connector.email;

import jakarta.mail.Authenticator;
import jakarta.mail.MessagingException;
import jakarta.mail.PasswordAuthentication;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.Transport;
import jakarta.mail.internet.MimeMessage;
import org.springframework.stereotype.Component;
import ru.net.messenger.connector.ConnectorNetworkGuard;

import java.util.Properties;

/**
 * Транспортный слой Jakarta Mail (IMAPS + SMTP) для EmailConnector.
 */
@Component
public class EmailTransport {

    private static final int CONNECT_TIMEOUT_MS = 10_000;

    public Store connectImap(EmailConnector.EmailCredentials creds) throws MessagingException {
        ConnectorNetworkGuard.validateHostAndPort(creds.imapHost(), creds.imapPort(), "IMAP");
        String host = creds.imapHost().trim();

        Properties props = new Properties();
        props.put("mail.store.protocol", "imaps");
        props.put("mail.imaps.host", host);
        props.put("mail.imaps.port", String.valueOf(creds.imapPort()));
        props.put("mail.imaps.connectiontimeout", String.valueOf(CONNECT_TIMEOUT_MS));
        props.put("mail.imaps.timeout", String.valueOf(CONNECT_TIMEOUT_MS));
        props.put("mail.imaps.writetimeout", String.valueOf(CONNECT_TIMEOUT_MS));
        props.put("mail.imaps.fetchsize", "1048576");
        props.put("mail.imaps.ssl.checkserveridentity", "true");

        Session session = Session.getInstance(props);
        Store store = session.getStore("imaps");
        store.connect(host, creds.imapPort(), creds.email(), creds.appPassword());
        return store;
    }

    public Session createSmtpSession(EmailConnector.EmailCredentials creds) {
        ConnectorNetworkGuard.validateHostAndPort(creds.smtpHost(), creds.smtpPort(), "SMTP");

        Properties props = new Properties();
        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.host", creds.smtpHost().trim());
        props.put("mail.smtp.port", String.valueOf(creds.smtpPort()));
        props.put("mail.smtp.connectiontimeout", String.valueOf(CONNECT_TIMEOUT_MS));
        props.put("mail.smtp.timeout", String.valueOf(CONNECT_TIMEOUT_MS));
        props.put("mail.smtp.ssl.checkserveridentity", "true");

        if (creds.smtpPort() == 465) {
            props.put("mail.smtp.ssl.enable", "true");
        } else {
            props.put("mail.smtp.starttls.enable", "true");
            props.put("mail.smtp.starttls.required", "true");
        }

        return Session.getInstance(props, new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication(creds.email(), creds.appPassword());
            }
        });
    }

    public void send(MimeMessage message) throws MessagingException {
        Transport.send(message);
    }
}
