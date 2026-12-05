package io.jmix.aibilly.service;

import io.jmix.aibilly.entity.ApiToken;

/**
 * The result of issuing a token: the stored row and the plain value, which exists only here —
 * it is shown to the owner once and never persisted.
 *
 * @param token      the saved token row (hash only)
 * @param plainToken the secret to hand to the owner
 */
public record IssuedApiToken(ApiToken token, String plainToken) {
}
