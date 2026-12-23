// AI-assisted with Codex. In-memory relational checks, no external connections.
package cn.shiguang.shop.mail;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;

class DemoMailboxTest {
  @Test
  void onlyDemoOrdersCanSendToOneFixedAddress() {
    var db = JdbcClient.create(new DriverManagerDataSource("jdbc:h2:mem:route;DB_CLOSE_DELAY=-1", "sa", ""));
    db.sql("CREATE TABLE app_user(id INT,username VARCHAR,role VARCHAR)").update();
    db.sql("CREATE TABLE shop_order(id INT,user_id INT,recipient_email VARCHAR,sample BOOLEAN)").update();
    db.sql("CREATE TABLE mail_outbox(id INT,order_id INT,recipient VARCHAR,status VARCHAR,event_type VARCHAR)").update();
    db.sql("INSERT INTO app_user VALUES (1,'demo','CUSTOMER'),(2,'other','CUSTOMER')").update();
    db.sql("INSERT INTO shop_order VALUES (1,1,'qq-demo@example.test',false),(2,2,'qq-demo@example.test',false)").update();
    db.sql("INSERT INTO mail_outbox VALUES (1,1,'qq-demo@example.test','SENDING','PAID'),"
        + "(2,2,'qq-demo@example.test','SENDING','PAID'),(3,1,'qq-demo@example.test','SENDING','UNKNOWN')").update();
    var source = new SimpleMailMessage();
    source.setTo(DemoMailbox.ALIAS);
    source.setBcc("unused@example.test");
    assertThat(new DemoMailbox(db, "", "", "LOCAL_CAPTURE").deliver(1, source)).isFalse();
    try (var sockets = mockConstruction(JavaMailSenderImpl.class, (mock, ctx) -> when(mock.getJavaMailProperties()).thenReturn(new java.util.Properties()))) {
      String target = "synthetic@qq.com";
      var route = new DemoMailbox(db, target, "x".repeat(16), "LOCAL_CAPTURE");
      var sender = sockets.constructed().get(0);
      assertThat(route.deliver(2, source)).isFalse();
      assertThat(route.deliver(3, source)).isFalse();
      source.setTo("other@example.test");
      assertThat(route.deliver(1, source)).isFalse();
      source.setTo(DemoMailbox.ALIAS);
      assertThat(route.deliver(1, source)).isTrue();
      var captured = ArgumentCaptor.forClass(SimpleMailMessage.class);
      verify(sender).send(captured.capture());
      assertThat(captured.getValue().getTo()).containsExactly(target);
      assertThat(captured.getValue().getBcc()).isNull();
      doThrow(new MailSendException("test failure")).when(sender).send(any(SimpleMailMessage.class));
      assertThatThrownBy(() -> route.deliver(1, source)).isInstanceOf(MailSendException.class);
    }
  }
}
