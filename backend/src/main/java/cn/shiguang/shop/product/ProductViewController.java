// AI-assisted with Codex. A detail view is an explicit customer action, not a side effect of GET.
package cn.shiguang.shop.product;

import cn.shiguang.shop.auth.ShopPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class ProductViewController {
  private final JdbcClient jdbc;

  public ProductViewController(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @PostMapping("/api/products/{id}/views")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void record(@AuthenticationPrincipal ShopPrincipal customer, @PathVariable long id) {
    if (customer == null || !"CUSTOMER".equals(customer.role()))
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅顾客可记录浏览");
    int inserted = jdbc.sql("""
            INSERT INTO product_view_log(user_id,product_id,product_name)
            SELECT :user,id,name FROM product WHERE id=:id AND active=TRUE
            """)
        .param("user", customer.id()).param("id", id).update();
    if (inserted == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "商品不存在或已下架");
  }
}
