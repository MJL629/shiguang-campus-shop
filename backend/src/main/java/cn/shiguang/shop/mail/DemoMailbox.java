// AI-assisted with Codex. Only replay classroom notifications to the operator's own mailbox.
package cn.shiguang.shop.mail;

import java.util.Properties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Component;

@Component
public class DemoMailbox {
  static final String ALIAS = "qq-demo@example.test";
  private final JdbcClient jdbc;
  private final String address;
  private final JavaMailSenderImpl transport;

  DemoMailbox(JdbcClient jdbc,
      @Value("${shop.qq.address:}") String address,
      @Value("${shop.qq.code:}") String code,
      @Value("${MAIL_MODE:LOCAL_CAPTURE}") String mode) {
    this.jdbc = jdbc;
    this.address = address;
    if (address.isEmpty() && code.isEmpty()) {
      transport = null;
      return;
    }
    if (!"LOCAL_CAPTURE".equals(mode) || !address.matches("[a-z0-9][a-z0-9._-]{1,60}@qq\\.com")
        || !code.matches("[A-Za-z0-9]{16}")) {
      throw new IllegalStateException("Invalid demo mailbox configuration");
    }
    transport = new JavaMailSenderImpl();
    transport.setDefaultEncoding("UTF-8");
    transport.setHost("smtp.qq.com");
    transport.setPort(587);
    transport.setUsername(address);
    transport.setPassword(code);
    Properties props = transport.getJavaMailProperties();
    for (String key : new String[] {"auth", "starttls.enable", "starttls.required", "ssl.checkserveridentity"})
      props.setProperty("mail.smtp." + key, "true");
    for (String key : new String[] {"connectiontimeout", "timeout", "writetimeout"})
      props.setProperty("mail.smtp." + key, "12000");
  }

  boolean deliver(long id, SimpleMailMessage source) {
    if (transport == null || source.getTo() == null || source.getTo().length != 1
        || !ALIAS.equals(source.getTo()[0])) return false;
    int eligible = jdbc.sql("""
        SELECT COUNT(*) FROM mail_outbox m
        JOIN shop_order o ON o.id=m.order_id JOIN app_user u ON o.user_id=u.id
        WHERE m.id=:id AND m.status='SENDING' AND m.recipient=:alias AND o.recipient_email=:alias
        AND m.event_type IN ('PAID','SHIPPED','COMPLETED') AND o.sample=FALSE
        AND u.username='demo' AND u.role='CUSTOMER'
        """).param("id", id).param("alias", ALIAS).query(Integer.class).single();
    if (eligible != 1) return false;
    // Never forward client-supplied To/Cc/Bcc headers or fall back to capture on SMTP failure.
    SimpleMailMessage message = new SimpleMailMessage();
    message.setFrom(address);
    message.setTo(address);
    message.setSubject(source.getSubject());
    message.setText(source.getText());
    transport.send(message);
    return true;
  }
}
