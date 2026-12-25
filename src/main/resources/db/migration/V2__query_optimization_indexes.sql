-- V2: Composite B-Tree indexes for keyset pagination, multi-criteria filtering,
-- and covering monthly/category aggregation queries on expenses.

-- 1. Keyset cursor feed & default listing ordered by (expense_date DESC, id DESC)
CREATE INDEX idx_expenses_user_deleted_date_id
    ON expenses (user_id, deleted, expense_date DESC, id DESC);

-- 2. Category-scoped filtering, category keyset feeds, and MonthlyBudget reconciliation queries
CREATE INDEX idx_expenses_user_deleted_category_date_id
    ON expenses (user_id, deleted, category_id, expense_date DESC, id DESC);

-- 3. Covering index for monthly summary and category breakdown aggregations
CREATE INDEX idx_expenses_user_deleted_date_summary
    ON expenses (user_id, deleted, expense_date, category_id, currency, amount);
