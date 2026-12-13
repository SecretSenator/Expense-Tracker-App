-- One-time bootstrap script for a fresh native MySQL 8.4 installation (e.g., Homebrew).
-- Once the database/user exists, Flyway automatically creates and migrates all tables
-- on application startup from classpath:db/migration (and createDatabaseIfNotExist=true
-- creates the schema automatically if the connecting user has privileges).
--
-- Usage:
--   /opt/homebrew/opt/mysql@8.4/bin/mysql -u root < src/main/resources/db/bootstrap/init-local-mysql.sql

CREATE DATABASE IF NOT EXISTS expense_tracker
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_unicode_ci;

CREATE USER IF NOT EXISTS 'expense_user'@'localhost' IDENTIFIED BY 'expense_pass';
CREATE USER IF NOT EXISTS 'expense_user'@'%' IDENTIFIED BY 'expense_pass';

GRANT ALL PRIVILEGES ON expense_tracker.* TO 'expense_user'@'localhost';
GRANT ALL PRIVILEGES ON expense_tracker.* TO 'expense_user'@'%';

FLUSH PRIVILEGES;
