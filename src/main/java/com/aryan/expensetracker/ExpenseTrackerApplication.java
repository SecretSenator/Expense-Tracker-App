package com.aryan.expensetracker;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point for the Expense Tracker REST API.
 * JPA auditing lives in {@link com.aryan.expensetracker.config.JpaAuditingConfig}
 * so {@code @WebMvcTest} slices do not require JPA metamodel beans.
 */
@SpringBootApplication
public class ExpenseTrackerApplication {

    public static void main(String[] args) {
        SpringApplication.run(ExpenseTrackerApplication.class, args);
    }
}
