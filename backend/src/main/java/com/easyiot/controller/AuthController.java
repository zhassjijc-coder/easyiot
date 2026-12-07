package com.easyiot.controller;

import com.easyiot.auth.JwtUtil;
import com.easyiot.auth.LoginUser;
import com.easyiot.common.BizException;
import com.easyiot.common.Result;
import com.easyiot.entity.User;
import com.easyiot.mapper.UserMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 认证接口: /api/auth/login, /api/auth/me
 */
@Slf4j
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final UserMapper userMapper;
    private final JwtUtil jwtUtil;
    private final BCryptPasswordEncoder passwordEncoder;

    @PostMapping("/login")
    public Result<Map<String, Object>> login(@RequestBody LoginRequest request) {
        if (request.getUsername() == null || request.getUsername().isBlank() || request.getUsername().length() > 64
                || request.getPassword() == null || request.getPassword().isBlank()) {
            throw new BizException("用户名和密码不能为空");
        }
        User user = userMapper.selectOne(
                new LambdaQueryWrapper<User>().eq(User::getUsername, request.getUsername()));
        if (user == null || !passwordEncoder.matches(request.getPassword(), user.getPassword())) {
            throw new BizException(401, "用户名或密码错误");
        }
        String token = jwtUtil.generate(user);
        LoginUser loginUser = new LoginUser(user.getId(), user.getUsername(), user.getRole());
        log.info("user {} logged in", user.getUsername());
        return Result.ok(Map.of("token", token, "user", loginUser));
    }

    @GetMapping("/me")
    public Result<LoginUser> me() {
        LoginUser user = com.easyiot.auth.UserContext.get();
        if (user == null) {
            throw new BizException(401, "未登录");
        }
        User dbUser = userMapper.selectById(user.getId());
        if (dbUser == null) {
            throw new BizException(401, "用户不存在");
        }
        return Result.ok(new LoginUser(dbUser.getId(), dbUser.getUsername(), dbUser.getRole()));
    }

    @Data
    public static class LoginRequest {
        private String username;
        private String password;
    }
}
