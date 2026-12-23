-- AI-assisted with Codex. Internal customer notes never enter the public session model.
ALTER TABLE app_user ADD COLUMN service_tag VARCHAR(20) NOT NULL DEFAULT 'NORMAL';
ALTER TABLE app_user ADD COLUMN service_note VARCHAR(300) NOT NULL DEFAULT '';

CREATE TABLE product_view_log (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id BIGINT NOT NULL,
    product_id BIGINT NOT NULL,
    product_name VARCHAR(100) NOT NULL,
    viewed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (user_id) REFERENCES app_user(id),
    FOREIGN KEY (product_id) REFERENCES product(id),
    INDEX idx_view_user_time (user_id, viewed_at, id)
);

-- All notifications before this migration were shipping notifications.
ALTER TABLE mail_outbox ADD COLUMN event_type VARCHAR(16) NOT NULL DEFAULT 'SHIPPED';
CREATE UNIQUE INDEX uq_mail_order_event ON mail_outbox(order_id, event_type);
CREATE INDEX idx_order_customer_paid ON shop_order(user_id, sample, paid_at, id);
