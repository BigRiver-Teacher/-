package com.example.elderly.service.impl;

import com.alibaba.fastjson2.JSON;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.dto.custom.*;
import com.example.elderly.service.CustomConfigService;
import com.example.elderly.util.LoginUserUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.util.List;

@Service
@RequiredArgsConstructor
public class CustomConfigServiceImpl implements CustomConfigService {
    private final JdbcTemplate db;
    private String user(){return "user:"+LoginUserUtil.getUserId();}
    private String mobileScope(String role) {
        String current=db.queryForObject("SELECT role FROM user WHERE id=? AND deleted=0 AND status='active'",String.class,LoginUserUtil.getUserId());
        if(role==null || role.isBlank())role=current;
        if(!List.of("admin","staff","elder","caregiver","supervisor","expert").contains(role)
                || (!role.equals(current) && !"admin".equals(current)))throw new BusinessException(403,"无该角色配置权限");
        return "role:"+role;
    }
    private <T> T load(String type,String scope,Class<T> clazz) {
        var rows=db.queryForList("""
            SELECT config_json FROM custom_config WHERE config_type=? AND (scope_key=? OR scope_key IS NULL)
            ORDER BY scope_key IS NULL, id DESC LIMIT 1
            """,String.class,type,scope);
        String value=rows.isEmpty()?"{}":rows.get(0);
        return JSON.parseObject(value==null?"{}":value,clazz);
    }
    private void save(String type,String scope,Object dto){
        String json=JSON.toJSONString(dto);
        if(json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>65000) throw new BusinessException(400,"配置过大");
        db.update("""
            INSERT INTO custom_config(config_type,config_json,scope_key,config_version) VALUES(?,?,?,2)
            ON DUPLICATE KEY UPDATE config_json=VALUES(config_json),config_version=2
            """,type,json,scope);
    }
    public SidebarConfigDTO getSidebarConfig(){return load("sidebar",user(),SidebarConfigDTO.class);}
    public void saveSidebarConfig(SidebarConfigDTO dto){save("sidebar",user(),dto);}
    public void resetSidebar(){saveSidebarConfig(new SidebarConfigDTO());}
    public DashboardConfigDTO getDashboardConfig(){return load("dashboard",user(),DashboardConfigDTO.class);}
    public void saveDashboardConfig(DashboardConfigDTO dto){save("dashboard",user(),dto);}
    public void resetDashboard(){saveDashboardConfig(new DashboardConfigDTO());}
    public MobileConfigDTO getMobileConfig(String role){return load("mobile",mobileScope(role),MobileConfigDTO.class);}
    public void saveMobileConfig(String role,MobileConfigDTO dto){save("mobile",mobileScope(role),dto);}
    public void resetMobile(String role){saveMobileConfig(role,new MobileConfigDTO());}
}
