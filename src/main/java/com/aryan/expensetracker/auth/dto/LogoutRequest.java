package com.aryan.expensetracker.auth.dto;

/**
 * Optional logout payload allowing explicit revocation of a refresh token alongside the caller's access token.
 */
public record LogoutRequest(String refreshToken) {
}
