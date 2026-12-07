package com.easyiot.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.easyiot.auth.LoginUser;
import com.easyiot.auth.UserContext;
import com.easyiot.common.BizException;
import com.easyiot.common.Result;
import com.easyiot.entity.User;
import com.easyiot.mapper.UserMapper;
import com.easyiot.websocket.RealtimeWebSocketHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.List;

@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class UserController {
    private static final String USER_ROLE = "USER";
    private final UserMapper users;
    private final BCryptPasswordEncoder passwords;
    private final RealtimeWebSocketHandler realtime;

    @GetMapping
    public Result<List<UserView>> list() {
        requireAdmin();
        return Result.ok(users.selectList(new LambdaQueryWrapper<User>()
                        .select(User::getId, User::getUsername, User::getRealName, User::getCreatedAt)
                        .eq(User::getRole, USER_ROLE).orderByDesc(User::getId))
                .stream().map(UserView::from).toList());
    }

    @GetMapping("/{id}")
    public Result<UserView> detail(@PathVariable Long id) {
        requireAdmin();
        return Result.ok(UserView.from(requireOrdinaryUser(id)));
    }

    @PostMapping
    public Result<UserView> create(@RequestBody UserRequest request) {
        requireAdmin();
        User user = new User();
        user.setUsername(username(request.username()));
        user.setRealName(realName(request.realName()));
        user.setPassword(encode(request.password()));
        user.setRole(USER_ROLE);
        user.setCreatedAt(System.currentTimeMillis());
        try {
            users.insert(user);
        } catch (DuplicateKeyException e) {
            throw new BizException(409, "用户名已存在");
        }
        return Result.ok(UserView.from(user));
    }

    @PutMapping("/{id}")
    public Result<UserView> update(@PathVariable Long id, @RequestBody UserRequest request) {
        requireAdmin();
        requireOrdinaryUser(id);
        boolean resetPassword = request.password() != null && !request.password().isEmpty();
        LambdaUpdateWrapper<User> update = new LambdaUpdateWrapper<User>()
                .eq(User::getId, id).eq(User::getRole, USER_ROLE)
                .set(User::getUsername, username(request.username()))
                .set(User::getRealName, realName(request.realName()));
        if (resetPassword) update.set(User::getPassword, encode(request.password()));
        try {
            users.update(null, update);
        } catch (DuplicateKeyException e) {
            throw new BizException(409, "用户名已存在");
        }
        if (resetPassword) realtime.disconnectUser(id);
        return Result.ok(UserView.from(requireOrdinaryUser(id)));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        requireAdmin();
        requireOrdinaryUser(id);
        if (users.delete(new LambdaQueryWrapper<User>().eq(User::getId, id).eq(User::getRole, USER_ROLE)) == 0) {
            throw BizException.notFound("用户");
        }
        realtime.disconnectUser(id);
        return Result.ok();
    }

    private User requireOrdinaryUser(Long id) {
        User user = users.selectById(id);
        if (user == null) throw BizException.notFound("用户");
        if (!USER_ROLE.equals(user.getRole())) throw new BizException(403, "只能管理普通用户");
        return user;
    }

    private static void requireAdmin() {
        LoginUser user = UserContext.get();
        if (user == null) throw new BizException(401, "未登录");
        if (!user.isAdmin()) throw new BizException(403, "仅管理员可管理用户");
    }

    private static String username(String value) {
        if (value == null || value.isBlank() || value.strip().length() > 64) {
            throw new BizException("用户名需为 1 至 64 个字符");
        }
        return value.strip();
    }

    private static String realName(String value) {
        if (value == null || value.isBlank()) return null;
        if (value.strip().length() > 64) throw new BizException("显示名称不能超过 64 个字符");
        return value.strip();
    }

    private String encode(String value) {
        if (value == null || value.isBlank() || value.length() < 8
                || value.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new BizException("密码至少 8 个字符，UTF-8 编码后最多 72 字节");
        }
        return passwords.encode(value);
    }

    public record UserRequest(String username, String realName, String password) {}

    public record UserView(Long id, String username, String realName, Long createdAt) {
        private static UserView from(User user) {
            return new UserView(user.getId(), user.getUsername(), user.getRealName(), user.getCreatedAt());
        }
    }
}
