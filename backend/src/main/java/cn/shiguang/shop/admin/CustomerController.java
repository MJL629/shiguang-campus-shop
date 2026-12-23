// AI-assisted with Codex. Customer-service fields are restricted to the admin endpoints.
package cn.shiguang.shop.admin;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin/customers")
public class CustomerController {
  private final JdbcClient jdbc;

  public CustomerController(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  public record Page<T>(List<T> items, long total, int page, int size) {}
  public record Customer(long id, String username, String displayName, String email,
      LocalDateTime createdAt, String serviceTag, String serviceNote, long viewCount,
      LocalDateTime lastViewedAt, long orderCount, BigDecimal paidTotal) {}
  public record Edit(@NotNull @Pattern(regexp = "NORMAL|FOLLOW_UP|REGULAR") String serviceTag,
      @NotNull @Size(max = 300) String serviceNote) {}
  public record Visit(long productId, String productName, LocalDateTime viewedAt) {}
  public record Purchase(String orderNumber, String status, LocalDateTime paidAt, long productId,
      String productName, int quantity, BigDecimal unitPrice) {}

  // A payment may contain many line items. Aggregate by order before considering product lines.
  private static final String PAID =
      " o.sample=FALSE AND o.status IN ('PAID','SHIPPED','COMPLETED') AND o.paid_at IS NOT NULL ";
  private static final String FILTER = """
       FROM app_user u WHERE u.role='CUSTOMER' AND
       (LOWER(u.username) LIKE LOWER(:pattern) ESCAPE '!'
        OR LOWER(u.display_name) LIKE LOWER(:pattern) ESCAPE '!'
        OR LOWER(u.email) LIKE LOWER(:pattern) ESCAPE '!')
      """;
  private static final String SUMMARY = """
      SELECT u.id,u.username,u.display_name,u.email,u.created_at,u.service_tag,u.service_note,
        (SELECT COUNT(*) FROM product_view_log v WHERE v.user_id=u.id) AS view_count,
        (SELECT MAX(v.viewed_at) FROM product_view_log v WHERE v.user_id=u.id) AS last_viewed_at,
        (SELECT COUNT(*) FROM shop_order o WHERE o.user_id=u.id AND %s) AS order_count,
        (SELECT COALESCE(SUM(o.total_amount),0) FROM shop_order o
           WHERE o.user_id=u.id AND %s) AS paid_total
      """.formatted(PAID, PAID);

  @GetMapping
  public Page<Customer> list(@RequestParam(defaultValue = "") @Size(max = 100) String keyword,
      @RequestParam(defaultValue = "1") @Min(1) @Max(1000000) int page,
      @RequestParam(defaultValue = "10") @Min(1) @Max(50) int size) {
    String pattern = "%" + keyword.strip().replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    long total = jdbc.sql("SELECT COUNT(*) " + FILTER).param("pattern", pattern)
        .query(Long.class).single();
    var items = jdbc.sql(SUMMARY + FILTER + " ORDER BY u.id DESC LIMIT :size OFFSET :offset")
        .param("pattern", pattern).param("size", size).param("offset", (page - 1) * size)
        .query(Customer.class).list();
    return new Page<>(items, total, page, size);
  }

  @PutMapping("/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void update(@PathVariable long id, @Valid @RequestBody Edit edit) {
    int changed = jdbc.sql("""
            UPDATE app_user SET service_tag=:tag,service_note=:note
            WHERE id=:id AND role='CUSTOMER'
            """)
        .param("tag", edit.serviceTag()).param("note", edit.serviceNote().strip())
        .param("id", id).update();
    if (changed == 0) requireCustomer(id);
  }

  private void requireCustomer(long id) {
    if (jdbc.sql("SELECT id FROM app_user WHERE id=:id AND role='CUSTOMER'")
        .param("id", id).query(Long.class).optional().isEmpty())
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "客户不存在");
  }

  @GetMapping("/{id}/views")
  public Page<Visit> views(@PathVariable long id,
      @RequestParam(defaultValue = "1") @Min(1) @Max(1000000) int page,
      @RequestParam(defaultValue = "6") @Min(1) @Max(50) int size) {
    requireCustomer(id);
    String from = " FROM product_view_log WHERE user_id=:id ";
    long total = jdbc.sql("SELECT COUNT(*)" + from).param("id",id).query(Long.class).single();
    var items = jdbc.sql("SELECT product_id,product_name,viewed_at" + from
            + "ORDER BY viewed_at DESC,id DESC LIMIT :size OFFSET :offset")
        .param("id",id).param("size", size).param("offset",(page-1)*size).query(Visit.class).list();
    return new Page<>(items,total,page,size);
  }

  @GetMapping("/{id}/purchases")
  public Page<Purchase> purchases(@PathVariable long id,
      @RequestParam(defaultValue = "1") @Min(1) @Max(1000000) int page,
      @RequestParam(defaultValue = "6") @Min(1) @Max(50) int size) {
    requireCustomer(id);
    // Use the immutable order snapshot even after a product is renamed or taken off the shelf.
    String from = " FROM shop_order o JOIN order_item i ON i.order_id=o.id WHERE o.user_id=:id AND " + PAID;
    long total = jdbc.sql("SELECT COUNT(*)" + from).param("id", id).query(Long.class).single();
    var items = jdbc.sql("""
            SELECT o.order_number,o.status,o.paid_at,i.product_id,i.product_name,i.quantity,i.unit_price
            """ + from + "ORDER BY o.paid_at DESC,o.id DESC,i.id LIMIT :size OFFSET :offset")
        .param("id", id).param("size",size).param("offset",(page-1)*size).query(Purchase.class).list();
    return new Page<>(items,total,page,size);
  }
}
