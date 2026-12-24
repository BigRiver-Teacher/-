package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.example.elderly.common.Result;
import com.example.elderly.common.UserStatusEnum;
import com.example.elderly.dto.user.UserQueryDTO;
import com.example.elderly.dto.user.ProfileUpdateDTO;
import com.example.elderly.dto.user.ChangePasswordDTO;
import com.example.elderly.dto.user.UserSaveDTO;
import com.example.elderly.entity.User;
import com.example.elderly.mapper.UserMapper;
import com.example.elderly.service.UserService;
import com.example.elderly.util.LoginUserUtil;
import com.example.elderly.vo.PageVO;
import com.example.elderly.vo.UserInfoVO;
import com.example.elderly.vo.UserVO;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.HashMap;
import java.util.List;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.service.AdminAudit;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.jdbc.core.JdbcTemplate;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class UserServiceImpl implements UserService {

    private final UserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final AdminAudit audit;
    private final JdbcTemplate db;
    private static final List<String> ROLES=List.of("admin","staff","expert","supervisor","caregiver","elder","resident");

    public Map<String, Object> options() {
        return Map.of("roles", ROLES, "assignable", assignable(), "communities", db.queryForList("""
            SELECT DISTINCT community FROM (
                SELECT community FROM user WHERE deleted=0 UNION SELECT community FROM care_resident
            ) c WHERE community IS NOT NULL AND TRIM(community)<>'' ORDER BY community
            """,String.class));
    }
    private List<String> assignable() {
        User actor=userMapper.selectById(LoginUserUtil.getUserId());
        if (actor!=null && "admin".equals(actor.getRole())) return ROLES;
        if (actor!=null && "staff".equals(actor.getRole())) return List.of("expert","supervisor","caregiver","elder");
        throw new BusinessException(403,"无账号管理权限");
    }
    private void checkTarget(User target) {
        if(target.getId().equals(LoginUserUtil.getUserId()) || !assignable().contains(target.getRole()))
            throw new BusinessException(403,"不能通过账号管理修改当前账号或该角色");
    }
    private void validate(UserSaveDTO dto) {
        if(!StringUtils.hasText(dto.getName()) || dto.getName().length()>100 || dto.getRole()==null || !assignable().contains(dto.getRole()))
            throw new BusinessException(400,"请检查姓名及可分配角色");
        if(dto.getStatus()!=null && !List.of("active","inactive").contains(dto.getStatus()))
            throw new BusinessException(400,"账号状态无效");
    }


    /** 重置后的默认密码（仅用于演示环境，生产请通过环境变量 APP_RESET_PASSWORD 覆盖）。 */
    @Value("${app.user.reset-password:123456}")
    private String resetPassword;

    @Override @Transactional
    public void updateProfile(ProfileUpdateDTO dto) {
        int affected=db.update("UPDATE user SET real_name=?,email=?,update_time=NOW() WHERE id=? AND deleted=0 AND status='active'",
                dto.getRealName().trim(),StringUtils.hasText(dto.getEmail()) ? dto.getEmail().trim() : null, LoginUserUtil.getUserId());
        audit.record("个人资料","UPDATE","更新姓名与邮箱");
        if(affected!=1)throw new BusinessException(409,"资料已变化，请重试");
    }
    @Override @Transactional
    public void changePassword(ChangePasswordDTO dto) {
        if(!dto.getNewPassword().equals(dto.getConfirmPassword()) || dto.getNewPassword().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>72)
            throw new BusinessException(400,"请核对新密码和确认密码，最长72字节");
        if(dto.getNewPassword().equals(dto.getOldPassword()))throw new BusinessException(400,"新密码必须与原密码不同");
        User u=userMapper.selectById(LoginUserUtil.getUserId());
        if(u==null||!passwordEncoder.matches(dto.getOldPassword(),u.getPassword()))throw new BusinessException(400,"原密码不正确");
        int affected=db.update("UPDATE user SET password=?,update_time=NOW() WHERE id=? AND password=? AND deleted=0 AND status='active'",
                passwordEncoder.encode(dto.getNewPassword()),u.getId(),u.getPassword());
        audit.record("个人资料","UPDATE","修改本人密码");
        if(affected!=1)throw new BusinessException(409,"密码已变化，请重试");
    }
    @Override
    public Result<UserInfoVO> getProfile() {
        Long userId;
        try {
            userId = LoginUserUtil.getUserId();
        } catch (RuntimeException e) {
            return Result.fail(401, "用户未登录");
        }
        User user = userMapper.selectById(userId);
        if (user == null) {
            return Result.fail(404, "用户不存在");
        }
        if (!"active".equalsIgnoreCase(user.getStatus())) return Result.fail(403, "账号已停用");
        UserInfoVO vo = new UserInfoVO();
        vo.setId(user.getId());
        vo.setUsername(user.getPhone());
        vo.setRealName(user.getRealName());
        vo.setRole(user.getRole());
        vo.setAvatar(user.getAvatar());
        vo.setEmail(user.getEmail());
        vo.setPhone(user.getPhone());
        return Result.success(vo);
    }

    private static final Map<String, String[]> ROLE_PERMISSIONS = new HashMap<>();
    static {
        ROLE_PERMISSIONS.put("admin", new String[]{"system:user:list","system:user:add","system:user:edit","system:user:delete","system:menu:manage","alert:handle","consult:assign","schedule:manage","model:manage","backup:manage","alert:archive","notification:publish","navigation:manage"});
        ROLE_PERMISSIONS.put("staff", new String[]{"system:user:list","system:user:add","system:user:edit","system:user:delete","alert:handle","consult:assign","schedule:manage","backup:manage"});
        ROLE_PERMISSIONS.put("expert", new String[]{"consult:reply","schedule:apply","elder:view","intervention:suggest"});
        ROLE_PERMISSIONS.put("caregiver", new String[]{"task:execute","alert:handle","health:record","gait:record","fall:record","space:inspect"});
        ROLE_PERMISSIONS.put("supervisor", new String[]{"task:execute","alert:handle","health:record","space:inspect","schedule:manage","apply:approve","team:view"});
        ROLE_PERMISSIONS.put("elder", new String[]{"sos:trigger","consult:create","message:send","elder:self:view"});
    }

    @Override
    public Result<String[]> getPermission() {
        Long userId;
        try {
            userId = LoginUserUtil.getUserId();
        } catch (RuntimeException e) {
            return Result.fail(401, "用户未登录");
        }
        User user = userMapper.selectById(userId);
        if(user==null || !"active".equals(user.getStatus()))return Result.fail(403,"账号已停用");
        String role = user.getRole();
        String[] perms = ROLE_PERMISSIONS.getOrDefault(role, new String[0]);
        return Result.success(perms);
    }

    @Override
    public Result<PageVO<UserVO>> list(UserQueryDTO dto) {
        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<>();
        wrapper.and(StringUtils.hasText(dto.getAccount()), q -> q.like(User::getAccount,dto.getAccount()).or().like(User::getPhone,dto.getAccount()));
        wrapper.eq(StringUtils.hasText(dto.getRole()),User::getRole,dto.getRole());
        wrapper.eq(StringUtils.hasText(dto.getCommunity()),User::getCommunity,dto.getCommunity());
        wrapper.eq(StringUtils.hasText(dto.getStatus()),User::getStatus,dto.getStatus());
        wrapper.orderByDesc(User::getId);
        Page<User> page = new Page<>(dto.getPage(), dto.getSize());
        Page<User> pageData = userMapper.selectPage(page, wrapper);
        PageVO<UserVO> vo = new PageVO<>();
        vo.setTotal(pageData.getTotal());
        vo.setList(pageData.getRecords().stream().map(u->{
            UserVO vo1 = new UserVO();
            vo1.setId(u.getId());
            vo1.setAccount(u.getAccount()==null?u.getPhone():u.getAccount());
            vo1.setName(u.getRealName());
            vo1.setRole(u.getRole());
            vo1.setCommunity(u.getCommunity());
            vo1.setStatus("active".equalsIgnoreCase(u.getStatus())?"active":"inactive");
            vo1.setLastLogin(u.getLastLogin());
            return vo1;
        }).collect(Collectors.toList()));
        return Result.success(vo);
    }

    @Override
    @Transactional
    public Result<Long> add(UserSaveDTO dto) {
        validate(dto);
        if ("resident".equals(dto.getRole())) {
            Long elderId=dto.getResidentElderId();
            if (elderId==null || db.queryForList("SELECT id FROM elder WHERE id=? AND deleted=0 FOR UPDATE",elderId).isEmpty())
                throw new BusinessException(400,"请选择有效的老人档案编号");
            if (!db.queryForList("SELECT user_id FROM resident_account WHERE elder_id=?",elderId).isEmpty())
                throw new BusinessException(409,"此老人已有本人账号");
        } else if (dto.getResidentElderId()!=null) {
            throw new BusinessException(400,"本人档案仅可绑定到老人本人账号");
        }
        LambdaQueryWrapper<User> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(User::getAccount,dto.getAccount()).or().eq(User::getPhone,dto.getAccount()).last("LIMIT 1");
        User exist = userMapper.selectOne(wrapper);
        String loginPhone=dto.getAccount();
        if(!StringUtils.hasText(loginPhone) || !loginPhone.matches("[0-9]{11}")) throw new BusinessException(400,"登录账号须为11位手机号");
        if(exist!=null){
            return Result.fail(400,"用户已存在");
        }
        User user = new User();
        user.setAccount(dto.getAccount());
        user.setUsername(dto.getAccount());
        user.setPhone(loginPhone);
        user.setRealName(dto.getName());
        user.setRole(dto.getRole());
        user.setCommunity(dto.getCommunity());
        user.setStatus(dto.getStatus()==null?"active":dto.getStatus());
        if (!StringUtils.hasText(dto.getPassword()) || dto.getPassword().length()<6 || dto.getPassword().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>72)
            throw new BusinessException(400,"请设置至少6个字符且不超过72字节的密码");
        user.setPassword(passwordEncoder.encode(dto.getPassword()));
        if(userMapper.insert(user)!=1) throw new BusinessException(500,"新账号写入失败");
        if ("resident".equals(dto.getRole())) {
            db.update("INSERT INTO resident_account(user_id,elder_id) VALUES(?,?)",user.getId(),dto.getResidentElderId());
            audit.record("账号权限","INSERT","绑定本人账号 #"+user.getId()+" 到老人档案 #"+dto.getResidentElderId());
        }
        audit.record("账号权限","INSERT","创建 #"+user.getId()+" 角色 "+dto.getRole());
        return Result.success(user.getId());
    }

    @Override
    @Transactional
    public Result<String> edit(Long id, UserSaveDTO dto) {
        User user = userMapper.selectOne(new LambdaQueryWrapper<User>().eq(User::getId,id).last("FOR UPDATE"));
        if (user == null) {
            return Result.fail(404, "用户不存在");
        }
        checkTarget(user);
        validate(dto);
        if (dto.getResidentElderId()!=null || (!user.getRole().equals(dto.getRole()) &&
                ("resident".equals(user.getRole()) || "resident".equals(dto.getRole()))))
            throw new BusinessException(400,"本人账号角色和档案绑定仅在新建时设置");
        user.setRealName(dto.getName());
        user.setRole(dto.getRole());
        user.setCommunity(dto.getCommunity()==null?"":dto.getCommunity());
        if(dto.getStatus()!=null) user.setStatus(dto.getStatus());
        audit.record("账号权限","UPDATE","编辑 #"+id+" 角色 "+dto.getRole());
        if(userMapper.updateById(user)!=1)throw new BusinessException(409,"用户更新失败");
        return Result.success("编辑成功" );
    }

    @Override
    @Transactional
    public Result<String> delete(Long id) {
        User user = userMapper.selectOne(new LambdaQueryWrapper<User>().eq(User::getId,id).last("FOR UPDATE"));
        if(user==null){
            return Result.fail(404,"用户不存在");
        }
        checkTarget(user);
        audit.record("账号权限","DELETE","删除 #"+id);
        if(userMapper.deleteById(id)!=1)throw new BusinessException(409,"删除失败");
        return Result.success("删除成功");
    }

    @Override
    @Transactional
    public Result<String> toggleStatus(Long id) {
        User user = userMapper.selectOne(new LambdaQueryWrapper<User>().eq(User::getId,id).last("FOR UPDATE"));
        if (user == null) {
            return Result.fail(404, "用户不存在");
        }
        checkTarget(user);
        String newStatus = UserStatusEnum.ACTIVE.getCode().equals(user.getStatus())
                ? UserStatusEnum.INACTIVE.getCode()
                : UserStatusEnum.ACTIVE.getCode();
        user.setStatus(newStatus);
        audit.record("账号权限","UPDATE","状态 #"+id+" "+newStatus);
        if(userMapper.updateById(user)!=1)throw new BusinessException(409,"用户更新失败");
        return Result.success("状态切换成功");
    }

    @Override
    @Transactional
    public Result<String> resetPassword(Long id) {
        User user = userMapper.selectOne(new LambdaQueryWrapper<User>().eq(User::getId,id).last("FOR UPDATE"));
        if (user == null) {
            return Result.fail(404, "用户不存在");
        }
        checkTarget(user);
        audit.record("账号权限","UPDATE","重置密码 #"+id);
        String initPassword = passwordEncoder.encode(resetPassword);
        user.setPassword(initPassword);
        if(userMapper.updateById(user)!=1)throw new BusinessException(409,"用户更新失败");
        return Result.success("密码重置成功");
    }
}
