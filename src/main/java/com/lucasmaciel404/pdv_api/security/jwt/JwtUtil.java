package com.lucasmaciel404.pdv_api.security.jwt;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.security.Key;
import java.util.Date;

@Component
public class JwtUtil {

    private final Key key;
    private final long expiration;

    public JwtUtil(
            @Value("${jwt.secret}") String secret,
            @Value("${jwt.expiration}") long expiration
    ) {
        this.key = Keys.hmacShaKeyFor(secret.getBytes());
        this.expiration = expiration;
    }

    /**
     * Instante de emissão em milissegundos. O {@code iat} padrão só tem
     * segundos; esta claim permite recusar com exatidão os tokens emitidos
     * antes de uma troca de senha (V14). Tokens antigos, sem ela, continuam
     * comparados pelo {@code iat}.
     */
    public static final String ISSUED_AT_MILLIS_CLAIM = "iat_ms";

    public String generateToken(String email) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .setSubject(email)
                .setIssuedAt(new Date(now))
                .claim(ISSUED_AT_MILLIS_CLAIM, now)
                .setExpiration(new Date(now + expiration))
                .signWith(key, SignatureAlgorithm.HS256)
                .compact();
    }

    /** {@code iat_ms} do token, ou null se ausente ou inválido (token emitido antes desta claim). */
    public static Long issuedAtMillis(Claims claims) {
        Object value = claims.get(ISSUED_AT_MILLIS_CLAIM);
        return value instanceof Number number ? number.longValue() : null;
    }

    public String extractEmail(String token) {
        return parseClaims(token).getSubject();
    }

    /**
     * Claims de um token válido (assinatura e expiração conferidas). Lança
     * {@code ExpiredJwtException} ou {@code JwtException} como antes.
     */
    public Claims parseClaims(String token) {
        return Jwts.parserBuilder()
                .setSigningKey(key)
                .build()
                .parseClaimsJws(token)
                .getBody();
    }

    public boolean validateToken(String token) {
        try {
            Jwts.parserBuilder()
                    .setSigningKey(key)
                    .build()
                    .parseClaimsJws(token);

            return true;
        } catch (JwtException e) {
            return false;
        }
    }
}