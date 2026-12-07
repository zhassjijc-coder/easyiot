package com.easyiot.auth;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import com.easyiot.entity.User;
import com.easyiot.mapper.UserMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.security.GeneralSecurityException;

/**
 * JWT 生成与解析 (jjwt 0.12.x)
 */
@Component
@RequiredArgsConstructor
public class JwtUtil {

    private final UserMapper userMapper;

    @Value("${iot.jwt.secret}")
    private String secret;

    @Value("${iot.jwt.expire-hours:24}")
    private long expireHours;

    private SecretKey key() {
        return Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
    }

    public String generate(User user) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .subject(user.getUsername())
                .claim("uid", user.getId())
                .claim("role", user.getRole())
                .claim("credential", credentialTag(user))
                .issuedAt(new Date(now))
                .expiration(new Date(now + expireHours * 3600_000L))
                .signWith(key())
                .compact();
    }

    public LoginUser authenticate(String token) {
        Claims claims = parse(token);
        User user = userMapper.selectById(claims.get("uid", Long.class));
        if (user == null || !credentialTag(user).equals(claims.get("credential", String.class))) {
            throw new IllegalArgumentException("Account credentials changed");
        }
        return new LoginUser(user.getId(), user.getUsername(), user.getRole());
    }

    private String credentialTag(User user) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String credential = "easyiot-session:" + user.getId() + ":" + user.getPassword();
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    mac.doFinal(credential.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot compute credential tag", e);
        }
    }

    /**
     * 解析 token,无效/过期抛出异常
     */
    public Claims parse(String token) {
        return Jwts.parser()
                .verifyWith(key())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
}
