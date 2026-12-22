package com.example.elderly.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.elderly.care.CareSettings;
import com.example.elderly.entity.Menu;
import com.example.elderly.entity.RoleMenu;
import com.example.elderly.entity.User;
import com.example.elderly.mapper.MenuMapper;
import com.example.elderly.mapper.RoleMenuMapper;
import com.example.elderly.mapper.UserMapper;
import com.example.elderly.service.MenuService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class MenuServiceImpl implements MenuService {
    @Resource
    public MenuMapper menuMapper;
    @Resource
    public UserMapper userMapper;
    @Resource
    public RoleMenuMapper roleMenuMapper;
    @Resource private CareSettings settings;

    private Menu careItem(long id, String path, String name, String icon) {
        Menu item=new Menu();
        item.setId(id);
        item.setParentId(0L);
        item.setVisible(true);
        item.setPath("/care/" + path);
        item.setName(name);
        item.setIcon(icon);
        item.setSort((int)-id);
        return item;
    }

    /** 智慧照护的功能入口来自服务端角色和开关，界面配置只调整显示。 */
    private List<Menu> careMenu(String role) {
        List<Menu> result = new ArrayList<>();
        if (!settings.isEnabled()) return result;
        boolean manager = List.of("admin", "staff", "supervisor").contains(role);
        boolean family = "elder".equals(role);
        result.add(careItem(-1, "work", "工作中心", "List"));
        if (manager) result.add(careItem(-2, "primary", "主责护工", "User"));
        if (!family) result.add(careItem(-3, "risk", "老人风险管理", "Warning"));
        if (!"expert".equals(role)) {
            result.add(careItem(-4, "alerts", family ? "求助进度" : "告警处置流程", "Bell"));
            result.add(careItem(-5, "visits", family ? "今日照护与历史服务" : "陪护服务管理", "Calendar"));
        }
        if (manager) result.add(careItem(-6, "consent", "服务照片授权", "Camera"));
        return result;
    }

    @Override
    public List<Menu> getDynamicMenuByUserId(Long userId) {
        // 1. 查用户角色
        User user = userMapper.selectById(userId);
        if(user==null || !"active".equalsIgnoreCase(user.getStatus()))return List.of();
        return menusForRole(user.getRole());
    }
    @Override
    public List<Menu> menusForRole(String role) {
        if (role == null || !List.of("admin","staff","supervisor","expert","caregiver","elder").contains(role)) return List.of();
        List<Menu> result = careMenu(role);
        // staff 为管理员端工作人员，复用管理员菜单
        if ("staff".equals(role)) {
            role = "admin";
        }
        // 2. 查该角色可访问的菜单ID
        LambdaQueryWrapper<RoleMenu> rmWrapper = new LambdaQueryWrapper<>();
        rmWrapper.eq(RoleMenu::getRole, role);
        List<RoleMenu> roleMenus = roleMenuMapper.selectList(rmWrapper);
        if (roleMenus == null || roleMenus.isEmpty()) {
            return result;
        }
        List<Long> menuIds = roleMenus.stream().map(RoleMenu::getMenuId).collect(Collectors.toList());
        // 3. 查可见菜单并按排序号排序
        LambdaQueryWrapper<Menu> wrapper = new LambdaQueryWrapper<>();
        wrapper.in(Menu::getId, menuIds).eq(Menu::getVisible, true).orderByAsc(Menu::getSort);
        List<Menu> allMenu = menuMapper.selectList(wrapper).stream()
                .filter(menu -> menu.getPath()==null || !menu.getPath().startsWith("/care/"))
                .toList();
        // 4. 构建菜单树（parent_id=0 为顶级）
        Map<Long, List<Menu>> parentMap = allMenu.stream()
                .collect(Collectors.groupingBy(Menu::getParentId));
        List<Menu> rootMenus = parentMap.getOrDefault(0L, new ArrayList<>());
        rootMenus.forEach(root -> buildTree(root, parentMap));
        result.addAll(rootMenus);
        return result;
    }

    private void buildTree(Menu parent, Map<Long, List<Menu>> parentMap) {
        List<Menu> children = parentMap.get(parent.getId());
        if (children != null && !children.isEmpty()) {
            parent.setChildren(children);
            children.forEach(child -> buildTree(child, parentMap));
        }
    }
}
