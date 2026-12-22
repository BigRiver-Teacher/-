package com.example.elderly.controller;

import com.example.elderly.annotation.RequireRole;
import com.example.elderly.common.Result;
import com.example.elderly.dto.user.UserQueryDTO;
import com.example.elderly.dto.user.UserSaveDTO;
import com.example.elderly.dto.user.ProfileUpdateDTO;
import com.example.elderly.dto.user.ChangePasswordDTO;
import com.example.elderly.service.UserService;
import com.example.elderly.vo.PageVO;
import com.example.elderly.vo.UserInfoVO;
import com.example.elderly.vo.UserVO;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

@Tag(name = "用户管理")
@RestController
@RequestMapping("/api/user")
@RequiredArgsConstructor
public class UserController {
    private final UserService userService;
    private final com.example.elderly.service.PrivateFiles files;
    private final org.springframework.jdbc.core.JdbcTemplate db;

    @RequireRole({"admin", "staff"})
    @GetMapping("/options")
    public Result<java.util.Map<String,Object>> options(){return Result.success(userService.options());}

    @PostMapping("/avatar")
    @org.springframework.transaction.annotation.Transactional
    public Result<UserInfoVO> avatar(@RequestParam("file") org.springframework.web.multipart.MultipartFile file){
        long uid=com.example.elderly.util.LoginUserUtil.getUserId();
        if(file.getSize()>2097152) throw new com.example.elderly.common.exception.BusinessException(400,"头像不能超过2MB");
        String old=db.queryForObject("SELECT avatar FROM user WHERE id=? AND deleted=0 FOR UPDATE",String.class,uid);
        String folder="avatar/"+uid;
        var saved=files.store(folder,file,true);
        db.update("UPDATE user SET avatar=? WHERE id=?",saved.key()+":"+saved.type(),uid);
        if(old!=null && old.matches("[a-f0-9]{64}:image/(jpeg|png)") && !old.startsWith(saved.key()))
            files.removeAfterCommit(folder,old.substring(0,64));
        return userService.getProfile();
    }

    @GetMapping("/avatar")
    public org.springframework.http.ResponseEntity<byte[]> avatar(){
        long uid=com.example.elderly.util.LoginUserUtil.getUserId();
        String value=db.queryForObject("SELECT avatar FROM user WHERE id=? AND deleted=0",String.class,uid);
        if(value==null || !value.matches("[a-f0-9]{64}:image/(jpeg|png)")) throw new com.example.elderly.common.exception.BusinessException(404,"未设置头像");
        return files.read("avatar/"+uid,value.substring(0,64),value.substring(65));
    }
    @GetMapping("/profile")
    public Result<UserInfoVO> getProfile(){
        return userService.getProfile();
    }
    @GetMapping("/permissions")
    public Result<String[]> getPermissions(){
        return userService.getPermission();
    }
    @PutMapping("/profile")
    public Result<UserInfoVO> updateProfile(@Valid @RequestBody ProfileUpdateDTO dto) {
        userService.updateProfile(dto);
        return userService.getProfile();
    }
    @PutMapping("/password")
    public Result<Void> changePassword(@Valid @RequestBody ChangePasswordDTO dto) {
        userService.changePassword(dto);
        return Result.success();
    }
    @RequireRole({"admin", "staff"})
    @GetMapping("/list")
    public Result<PageVO<UserVO>> list(UserQueryDTO query){
        return userService.list(query);
    }
    @RequireRole({"admin", "staff"})
    @PostMapping
    public Result<Long> add(@Valid @RequestBody UserSaveDTO dto){

        return userService.add(dto);
    }
    @RequireRole({"admin", "staff"})
    @PutMapping("/{id}")
    public Result<String> edit(@PathVariable Long id,
                             @Valid @RequestBody UserSaveDTO dto){
       return userService.edit(id,dto);
    }
    @RequireRole({"admin", "staff"})
    @DeleteMapping("/{id}")
    public Result<String> delete(@PathVariable Long id){
        return userService.delete(id);
    }
    @RequireRole({"admin", "staff"})
    @PutMapping("/{id}/toggle-status")
    public Result<String> toggleStatus(@PathVariable Long id){

        return    userService.toggleStatus(id);
    }
    @RequireRole({"admin", "staff"})
    @PutMapping("/{id}/reset-password")
    public Result<String> resetPwd(@PathVariable Long id){

        return  userService.resetPassword(id);
    }

}
