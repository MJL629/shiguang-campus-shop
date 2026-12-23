// AI-assisted integration tests with Codex. Tests database transactions and user ownership.
package cn.shiguang.shop;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import cn.shiguang.shop.auth.ShopPrincipal;
import cn.shiguang.shop.cart.CartService;
import cn.shiguang.shop.order.OrderService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:flow;MODE=MySQL;DB_CLOSE_DELAY=-1",
      "spring.datasource.username=sa",
      "spring.datasource.password=",
      "spring.datasource.driver-class-name=org.h2.Driver",
      "MAIL_POLL_MS=3600000"
    })
@AutoConfigureMockMvc
@Transactional
class ShoppingFlowTest {
  @Autowired MockMvc mvc;
  @Autowired JdbcClient jdbc;
  @Autowired CartService cart;
  @Autowired OrderService orders;
  @Autowired ObjectMapper json;

  long user(String suffix) {
    String name = "test_" + suffix + UUID.randomUUID().toString().substring(0, 8);
    jdbc.sql(
            "INSERT INTO app_user(username,display_name,email,password_hash) VALUES"
                + " (:name,'Test',:email,'test-only')")
        .param("name", name)
        .param("email", name + "@example.test")
        .update();
    return jdbc.sql("SELECT id FROM app_user WHERE username=:name")
        .param("name", name)
        .query(Long.class)
        .single();
  }

  OrderService.Address address() {
    return new OrderService.Address("测试顾客", "test@example.test", "13800000000", "校园测试地址第一教学楼");
  }

  @Test
  void checkoutIsIdempotentAndPaymentCannotBeDuplicated() {
    long user = user("a");
    int before = jdbc.sql("SELECT stock FROM product WHERE id=1").query(Integer.class).single();
    cart.add(user, 1, 2);
    String key = UUID.randomUUID().toString();
    var first = orders.checkout(user, key, address());
    var second = orders.checkout(user, key, address());
    assertThat(second.id()).isEqualTo(first.id());
    assertThat(first.totalAmount()).isEqualByComparingTo("56.00");
    assertThat(cart.get(user).items()).isEmpty();
    assertThat(jdbc.sql("SELECT stock FROM product WHERE id=1").query(Integer.class).single())
        .isEqualTo(before - 2);
    orders.pay(user, first.id());
    orders.pay(user, first.id());
    assertThat(
            jdbc.sql("SELECT COUNT(*) FROM payment_record WHERE order_id=:id")
                .param("id", first.id())
                .query(Long.class)
                .single())
        .isEqualTo(1);
  }

  @Test
  @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
  void failedCheckoutRollsBackPreviouslyReservedStock() {
    long user = user("b");
    int before = jdbc.sql("SELECT stock FROM product WHERE id=1").query(Integer.class).single();
    int secondBefore =
        jdbc.sql("SELECT stock FROM product WHERE id=2").query(Integer.class).single();
    try {
      cart.add(user, 1, 2);
      cart.add(user, 2, 2);
      jdbc.sql("UPDATE product SET stock=0 WHERE id=2").update();
      assertThatThrownBy(() -> orders.checkout(user, UUID.randomUUID().toString(), address()))
          .hasMessageContaining("409");
      assertThat(jdbc.sql("SELECT stock FROM product WHERE id=1").query(Integer.class).single())
          .isEqualTo(before);
      assertThat(cart.get(user).items()).hasSize(2);
    } finally {
      jdbc.sql("UPDATE product SET stock=:stock WHERE id=2").param("stock", secondBefore).update();
    }
  }

  @Test
  void cancellationRestoresStockExactlyOnce() {
    long user = user("c");
    int before = jdbc.sql("SELECT stock FROM product WHERE id=1").query(Integer.class).single();
    cart.add(user, 1, 1);
    var order = orders.checkout(user, UUID.randomUUID().toString(), address());
    orders.cancel(user, order.id());
    orders.cancel(user, order.id());
    assertThat(jdbc.sql("SELECT stock FROM product WHERE id=1").query(Integer.class).single())
        .isEqualTo(before);
    assertThatThrownBy(() -> orders.pay(user, order.id())).hasMessageContaining("409");
  }

  @Test
  void shippingRequiresPaymentAndQueuesMailAtomically() {
    long user = user("d");
    cart.add(user, 1, 1);
    var order = orders.checkout(user, UUID.randomUUID().toString(), address());
    assertThatThrownBy(() -> orders.ship(order.id(), "DEMO-001")).hasMessageContaining("409");
    var paid = orders.pay(user, order.id());
    assertThat(paid.paymentReference()).startsWith("DEMO-");
    assertThat(orders.pay(user, order.id()).paymentReference()).isEqualTo(paid.paymentReference());
    assertThatThrownBy(() -> orders.complete(user, order.id())).hasMessageContaining("409");
    orders.ship(order.id(), "DEMO-001");
    assertThat(orders.get(user, order.id(), false).status()).isEqualTo("SHIPPED");
    assertThatThrownBy(() -> orders.ship(order.id(), "DEMO-002")).hasMessageContaining("409");
    assertThat(orders.complete(user, order.id()).status()).isEqualTo("COMPLETED");
    assertThat(orders.complete(user, order.id()).completedAt()).isNotNull();
    var events = jdbc.sql("SELECT event_type FROM mail_outbox WHERE order_id=:id ORDER BY id")
        .param("id", order.id()).query(String.class).list();
    assertThat(events).containsExactly("PAID", "SHIPPED", "COMPLETED");
    var messages = jdbc.sql("SELECT body FROM mail_outbox WHERE order_id=:id ORDER BY id")
        .param("id", order.id()).query(String.class).list();
    assertThat(messages.get(0)).contains(paid.paymentReference(), order.orderNumber());
    assertThat(messages.get(1)).contains("DEMO-001");
    assertThat(messages.get(2)).contains("确认收货");
  }

  private UsernamePasswordAuthenticationToken as(long id, String role) {
    return UsernamePasswordAuthenticationToken.authenticated(
        new ShopPrincipal(id, "visitor", role), null,
        List.of(new SimpleGrantedAuthority("ROLE_" + role)));
  }

  @Test
  void onlyCustomersCanLogActiveProductsAndOnlyStaffCanSeeAndEditProfiles() throws Exception {
    long id = user("log"), staff = user("admin");
    jdbc.sql("UPDATE app_user SET role='ADMIN' WHERE id=:id").param("id", staff).update();
    var customer = as(id, "CUSTOMER");
    var admin = as(staff, "ADMIN");
    String profile = "/api/admin/customers/" + id;
    mvc.perform(post("/api/products/1/views").with(csrf())).andExpect(status().isUnauthorized());
    mvc.perform(post("/api/products/1/views").with(authentication(admin)).with(csrf()))
        .andExpect(status().isForbidden());
    mvc.perform(post("/api/products/1/views").with(authentication(customer)))
        .andExpect(status().isForbidden());
    mvc.perform(post("/api/products/1/views").with(authentication(customer)).with(csrf()))
        .andExpect(status().isNoContent());
    jdbc.sql("UPDATE product SET active=FALSE WHERE id=1").update();
    mvc.perform(post("/api/products/1/views").with(authentication(customer)).with(csrf()))
        .andExpect(status().isNotFound());
    mvc.perform(get(profile + "/views").with(authentication(customer))).andExpect(status().isForbidden());
    mvc.perform(get(profile + "/views").with(authentication(admin)))
        .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
        .andExpect(jsonPath("$.items[0].productId").value(1));
    mvc.perform(get("/api/admin/customers/" + staff + "/views").with(authentication(admin)))
        .andExpect(status().isNotFound());
    String edit = "{\"serviceTag\":\"FOLLOW_UP\",\"serviceNote\":\"  留意补货  \"}";
    mvc.perform(put(profile).with(authentication(customer)).with(csrf()).contentType("application/json").content(edit))
        .andExpect(status().isForbidden());
    mvc.perform(put(profile).with(authentication(admin)).with(csrf()).contentType("application/json")
        .content(edit.replace("FOLLOW_UP", "ADMIN"))).andExpect(status().isBadRequest());
    mvc.perform(put(profile).with(authentication(admin)).with(csrf()).contentType("application/json").content(edit))
        .andExpect(status().isNoContent());
    mvc.perform(get("/api/admin/customers").param("keyword", "test_log").with(authentication(admin)))
        .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
        .andExpect(jsonPath("$.items[0].viewCount").value(1))
        .andExpect(jsonPath("$.items[0].serviceNote").value("留意补货"))
        .andExpect(jsonPath("$.items[0].passwordHash").doesNotExist());
    mvc.perform(get("/api/admin/customers").param("keyword", "%").with(authentication(admin)))
        .andExpect(jsonPath("$.total").value(0));
    mvc.perform(get("/api/auth/session").with(authentication(customer)))
        .andExpect(jsonPath("$.user.serviceNote").doesNotExist());
  }

  @Test
  void purchaseLogCountsPaidOrdersOnceAndKeepsProductSnapshots() throws Exception {
    long id = user("buyer");
    var admin = as(1000000, "ADMIN");
    String path = "/api/admin/customers/" + id + "/purchases";
    for (String state : List.of("pending", "cancelled", "sample", "paid")) {
      cart.add(id, 1, 1);
      if (state.equals("paid")) cart.add(id, 2, 1);
      var order = orders.checkout(id, UUID.randomUUID().toString(), address());
      if (state.equals("cancelled")) orders.cancel(id, order.id());
      if (state.equals("sample") || state.equals("paid")) orders.pay(id, order.id());
      if (state.equals("sample"))
        jdbc.sql("UPDATE shop_order SET sample=TRUE WHERE id=:id").param("id",order.id()).update();
    }
    jdbc.sql("UPDATE product SET name='新名称', active=FALSE WHERE id=1").update();
    mvc.perform(get(path).with(authentication(as(id, "CUSTOMER")))).andExpect(status().isForbidden());
    mvc.perform(get(path).param("size", "1").with(authentication(admin)))
        .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2))
        .andExpect(jsonPath("$.items.length()").value(1))
        .andExpect(jsonPath("$.items[0].productName").value(org.hamcrest.Matchers.not("新名称")));
    mvc.perform(get("/api/admin/customers").param("keyword","test_buyer").with(authentication(admin)))
        .andExpect(jsonPath("$.items[0].orderCount").value(1))
        .andExpect(jsonPath("$.items[0].paidTotal").value(org.hamcrest.Matchers.greaterThan(28.0)));
  }

  @Test
  void customerCannotReadAnotherCustomersOrderOrAccessAdmin() throws Exception {
    long owner = user("e"), other = user("f");
    cart.add(owner, 1, 1);
    var order = orders.checkout(owner, UUID.randomUUID().toString(), address());
    var auth =
        UsernamePasswordAuthenticationToken.authenticated(
            new ShopPrincipal(other, "other", "CUSTOMER"),
            null,
            List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")));
    mvc.perform(get("/api/orders/" + order.id()).with(authentication(auth)))
        .andExpect(status().isNotFound());
    mvc.perform(get("/api/admin/stats").with(authentication(auth)))
        .andExpect(status().isForbidden());
    mvc.perform(get("/api/cart")).andExpect(status().isUnauthorized());
  }

  @Test
  void registrationLoginLogoutAndCsrfWork() throws Exception {
    String username = "member_" + UUID.randomUUID().toString().substring(0, 8);
    String body =
        json.writeValueAsString(
            java.util.Map.of(
                "username",
                username,
                "displayName",
                "测试用户",
                "email",
                username + "@example.test",
                "password",
                "TestPassword-123"));
    mvc.perform(post("/api/auth/register").contentType("application/json").content(body))
        .andExpect(status().isForbidden());
    var result =
        mvc.perform(
                post("/api/auth/register")
                    .with(csrf())
                    .contentType("application/json")
                    .content(body))
            .andExpect(status().isCreated())
            .andReturn();
    MockHttpSession session = (MockHttpSession) result.getRequest().getSession(false);
    mvc.perform(get("/api/auth/session").session(session))
        .andExpect(jsonPath("$.user.username").value(username));
    String hash =
        jdbc.sql("SELECT password_hash FROM app_user WHERE username=:name")
            .param("name", username)
            .query(String.class)
            .single();
    assertThat(hash).startsWith("$2").doesNotContain("TestPassword");
    mvc.perform(
            post("/api/auth/register").with(csrf()).contentType("application/json").content(body))
        .andExpect(status().isConflict());
    mvc.perform(post("/api/auth/logout").session(session).with(csrf()))
        .andExpect(status().isNoContent());
    mvc.perform(get("/api/cart")).andExpect(status().isUnauthorized());
    mvc.perform(
            post("/api/auth/login")
                .with(csrf())
                .contentType("application/json")
                .content(
                    json.writeValueAsString(
                        java.util.Map.of("username", username, "password", "wrong-password"))))
        .andExpect(status().isUnauthorized());
    mvc.perform(
            post("/api/auth/login")
                .with(csrf())
                .contentType("application/json")
                .content(
                    json.writeValueAsString(
                        java.util.Map.of("username", username, "password", "TestPassword-123"))))
        .andExpect(status().isOk());
  }

  @Test
  @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
  void onlyOneBuyerCanReserveTheLastItem() throws Exception {
    long first = user("race1"), second = user("race2");
    int before = jdbc.sql("SELECT stock FROM product WHERE id=1").query(Integer.class).single();
    jdbc.sql("UPDATE product SET stock=1 WHERE id=1").update();
    cart.add(first, 1, 1);
    cart.add(second, 1, 1);
    var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
    var gate = new java.util.concurrent.CountDownLatch(1);
    try {
      java.util.concurrent.Callable<Boolean> buyFirst =
          () -> {
            gate.await();
            try {
              orders.checkout(first, UUID.randomUUID().toString(), address());
              return true;
            } catch (org.springframework.web.server.ResponseStatusException error) {
              return false;
            }
          };
      java.util.concurrent.Callable<Boolean> buySecond =
          () -> {
            gate.await();
            try {
              orders.checkout(second, UUID.randomUUID().toString(), address());
              return true;
            } catch (org.springframework.web.server.ResponseStatusException error) {
              return false;
            }
          };
      var a = executor.submit(buyFirst);
      var b = executor.submit(buySecond);
      gate.countDown();
      int successes =
          (a.get(10, java.util.concurrent.TimeUnit.SECONDS) ? 1 : 0)
              + (b.get(10, java.util.concurrent.TimeUnit.SECONDS) ? 1 : 0);
      assertThat(successes).isEqualTo(1);
      assertThat(jdbc.sql("SELECT stock FROM product WHERE id=1").query(Integer.class).single())
          .isZero();
    } finally {
      executor.shutdownNow();
      jdbc.sql("UPDATE product SET stock=:stock WHERE id=1").param("stock", before).update();
    }
  }
}
