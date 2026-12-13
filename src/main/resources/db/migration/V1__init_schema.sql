-- V1: Initial core schema for Expense Tracker REST API
-- Designed for financial precision (DECIMAL(19,4)), optimistic locking (@Version),
-- idempotency tracking, soft deletes, and strict referential integrity.

CREATE TABLE users (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    email           VARCHAR(255)    NOT NULL,
    password_hash   VARCHAR(255)    NOT NULL,
    full_name       VARCHAR(120)    NOT NULL,
    role            VARCHAR(32)     NOT NULL DEFAULT 'ROLE_USER',
    active          BOOLEAN         NOT NULL DEFAULT TRUE,
    version         BIGINT          NOT NULL DEFAULT 0,
    created_at      DATETIME(6)     NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at      DATETIME(6)     NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uk_users_email UNIQUE (email)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE categories (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    user_id         BIGINT          NULL,
    name            VARCHAR(80)     NOT NULL,
    description     VARCHAR(255)    NULL,
    system_default  BOOLEAN         NOT NULL DEFAULT FALSE,
    deleted         BOOLEAN         NOT NULL DEFAULT FALSE,
    scope_owner_id  BIGINT          GENERATED ALWAYS AS (IFNULL(user_id, 0)) STORED,
    version         BIGINT          NOT NULL DEFAULT 0,
    created_at      DATETIME(6)     NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at      DATETIME(6)     NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_categories_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT uk_categories_owner_name UNIQUE (scope_owner_id, name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE expenses (
    id              BIGINT          NOT NULL AUTO_INCREMENT,
    user_id         BIGINT          NOT NULL,
    category_id     BIGINT          NOT NULL,
    amount          DECIMAL(19, 4)  NOT NULL,
    currency        VARCHAR(3)      NOT NULL DEFAULT 'INR',
    description     VARCHAR(255)    NOT NULL,
    merchant        VARCHAR(120)    NULL,
    expense_date    DATE            NOT NULL,
    payment_method  VARCHAR(32)     NOT NULL,
    deleted         BOOLEAN         NOT NULL DEFAULT FALSE,
    deleted_at      DATETIME(6)     NULL,
    version         BIGINT          NOT NULL DEFAULT 0,
    created_at      DATETIME(6)     NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at      DATETIME(6)     NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    created_by      VARCHAR(255)    NULL,
    updated_by      VARCHAR(255)    NULL,
    PRIMARY KEY (id),
    CONSTRAINT fk_expenses_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_expenses_category FOREIGN KEY (category_id) REFERENCES categories (id),
    CONSTRAINT chk_expenses_amount_positive CHECK (amount > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE INDEX idx_expenses_user_id ON expenses (user_id);
CREATE INDEX idx_expenses_category_id ON expenses (category_id);

CREATE TABLE monthly_budgets (
    id                  BIGINT          NOT NULL AUTO_INCREMENT,
    user_id             BIGINT          NOT NULL,
    category_id         BIGINT          NULL,
    budget_year         INT             NOT NULL,
    budget_month        INT             NOT NULL,
    limit_amount        DECIMAL(19, 4)  NOT NULL,
    spent_amount        DECIMAL(19, 4)  NOT NULL DEFAULT 0.0000,
    currency            VARCHAR(3)      NOT NULL DEFAULT 'INR',
    alert_80_sent       BOOLEAN         NOT NULL DEFAULT FALSE,
    alert_100_sent      BOOLEAN         NOT NULL DEFAULT FALSE,
    scope_category_id   BIGINT          GENERATED ALWAYS AS (IFNULL(category_id, 0)) STORED,
    version             BIGINT          NOT NULL DEFAULT 0,
    created_at          DATETIME(6)     NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at          DATETIME(6)     NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_budgets_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT fk_budgets_category FOREIGN KEY (category_id) REFERENCES categories (id),
    CONSTRAINT uk_budgets_user_scope_month UNIQUE (user_id, scope_category_id, budget_year, budget_month),
    CONSTRAINT chk_budgets_month_range CHECK (budget_month BETWEEN 1 AND 12),
    CONSTRAINT chk_budgets_limit_positive CHECK (limit_amount > 0),
    CONSTRAINT chk_budgets_spent_non_negative CHECK (spent_amount >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE idempotency_records (
    id                  BIGINT          NOT NULL AUTO_INCREMENT,
    user_id             BIGINT          NOT NULL,
    idempotency_key     VARCHAR(128)    NOT NULL,
    request_method      VARCHAR(10)     NOT NULL,
    request_path        VARCHAR(255)    NOT NULL,
    request_hash        VARCHAR(64)     NOT NULL,
    response_status     INT             NOT NULL,
    response_body       TEXT            NULL,
    expires_at          DATETIME(6)     NOT NULL,
    created_at          DATETIME(6)     NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_idempotency_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT uk_idempotency_user_key UNIQUE (user_id, idempotency_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Seed default system categories (scope_owner_id = 0)
INSERT INTO categories (user_id, name, description, system_default, deleted, version)
VALUES
    (NULL, 'Food & Dining', 'Groceries, restaurants, cafes, and meal deliveries', TRUE, FALSE, 0),
    (NULL, 'Transportation', 'Fuel, public transit, cab rides, and vehicle maintenance', TRUE, FALSE, 0),
    (NULL, 'Housing & Utilities', 'Rent, electricity, water, internet, and maintenance', TRUE, FALSE, 0),
    (NULL, 'Healthcare', 'Medical consultations, pharmacy, and health insurance', TRUE, FALSE, 0),
    (NULL, 'Entertainment', 'Movies, events, games, and leisure activities', TRUE, FALSE, 0),
    (NULL, 'Shopping', 'Clothing, electronics, and household items', TRUE, FALSE, 0),
    (NULL, 'Travel', 'Flights, hotels, and vacation expenses', TRUE, FALSE, 0),
    (NULL, 'Education', 'Books, courses, certifications, and tuition', TRUE, FALSE, 0),
    (NULL, 'Subscriptions', 'Streaming, cloud storage, and recurring memberships', TRUE, FALSE, 0),
    (NULL, 'Other', 'Miscellaneous uncategorized expenses', TRUE, FALSE, 0);
