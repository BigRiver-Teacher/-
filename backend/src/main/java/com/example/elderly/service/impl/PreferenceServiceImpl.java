package com.example.elderly.service.impl;

import com.alibaba.fastjson2.JSON;
import com.example.elderly.common.exception.BusinessException;
import com.example.elderly.util.LoginUserUtil;
import com.example.elderly.entity.Notification;
import com.example.elderly.mapper.NotificationMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.elderly.dto.TestPushDTO;
import com.example.elderly.dto.preference.PreferenceConfigDTO;
import java.util.List;
import com.example.elderly.service.AdminAudit;
import com.example.elderly.service.notice.NotificationPolicy;
import com.example.elderly.service.notice.GatewayDispatcher;
import com.example.elderly.entity.PreferenceConfig;
import com.example.elderly.mapper.PreferenceConfigMapper;
import com.example.elderly.service.PreferenceService;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PreferenceServiceImpl implements PreferenceService {
    @Resource
    private PreferenceConfigMapper configMapper;
    @Resource private NotificationMapper notifications;
    @Resource private AdminAudit audit;
    @Resource private GatewayDispatcher gateway;
    @Resource private org.springframework.jdbc.core.JdbcTemplate db;
    private static final List<String> CHANNELS = List.of("app","wechat","sms","phone","email","APP","WECHAT","SMS","PHONE","EMAIL");
    @Override
    public PreferenceConfigDTO getConfig() {
        LambdaQueryWrapper<PreferenceConfig> wrapper = new LambdaQueryWrapper<>();
        PreferenceConfig config = configMapper.selectOne(wrapper.orderByAsc(PreferenceConfig::getId).last("LIMIT 1"));
        if(config==null){
            return new PreferenceConfigDTO();
        }
        PreferenceConfigDTO dto = new PreferenceConfigDTO();

        dto.setChannels(parseList(config.getChannels(), PreferenceConfigDTO.ChannelItem.class));
        dto.setLevelFilters(parseList(config.getLevelFiters(), PreferenceConfigDTO.LevelFilterItem.class));
        dto.setScenes(parseList(config.getScenes(), PreferenceConfigDTO.SceneItem.class));
        dto.setSilentPeriods(parseList(config.getSilentPeriods(), PreferenceConfigDTO.SilentPeriodItem.class));
        dto.setTemplates(parseList(config.getTemplates(), PreferenceConfigDTO.TemplateItem.class));
        dto.setReceivers(parseList(config.getReceivers(), PreferenceConfigDTO.ReceiverItem.class));
        return dto;
    }

    private <T> List<T> parseList(String json, Class<T> clazz) {
        try {
            return JSON.parseArray(json, clazz);
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    @Transactional
    public boolean saveConfig(PreferenceConfigDTO dto) {
        if (dto.getChannels()==null || dto.getChannels().stream().anyMatch(c -> c==null || c.getCode()==null || !CHANNELS.contains(c.getCode()))
            || dto.getLevelFilters()==null || dto.getLevelFilters().stream().anyMatch(l -> l==null || l.getCode()==null || !List.of("urgent","important","normal","CRITICAL","HIGH","MEDIUM","LOW").contains(l.getCode())
                || l.getChannels()==null || l.getChannels().stream().anyMatch(c->c==null || !CHANNELS.contains(c))
                || ("normal".equals(NotificationPolicy.filterLevel(l.getCode())) && l.getChannels().stream().anyMatch(c->!"app".equalsIgnoreCase(c))))
            || dto.getScenes()==null || dto.getScenes().stream().anyMatch(s->s==null || s.getName()==null || s.getName().isBlank()
                || (s.getDelayMin()!=null && (s.getDelayMin()<0 || s.getDelayMin()>120)) || s.getChannels()==null || s.getChannels().stream().anyMatch(c->c==null || !CHANNELS.contains(c))))
            throw new BusinessException(400,"请核对通知渠道及等级设置");
        if (dto.getTemplates()!=null && dto.getTemplates().stream().anyMatch(t -> t==null || t.getScene()==null
                || t.getContent()==null || t.getContent().length()>1000)) throw new BusinessException(400,"请核对模板，最多1000字");
        if (dto.getSilentPeriods()!=null) for(var period:dto.getSilentPeriods()) {
            try {
                if (java.time.LocalTime.parse(period.getStart()).equals(java.time.LocalTime.parse(period.getEnd())))
                    throw new IllegalArgumentException();
            } catch (RuntimeException invalid) {throw new BusinessException(400,"请设置有效的静音时段");}
        }
        LambdaQueryWrapper<PreferenceConfig> wrapper = new LambdaQueryWrapper<>();
        if (NotificationPolicy.afterSilence(java.time.LocalDate.now().atStartOfDay(), dto.getSilentPeriods()) == null)
            throw new BusinessException(400,"静默时段不能覆盖全天");
        PreferenceConfig cfg = configMapper.selectOne(wrapper.orderByAsc(PreferenceConfig::getId).last("LIMIT 1 FOR UPDATE"));
        if(cfg==null){
            cfg=new PreferenceConfig();
        }
        cfg.setChannels(JSON.toJSONString(dto.getChannels()));
        cfg.setLevelFiters(JSON.toJSONString(dto.getLevelFilters()));
        cfg.setScenes(JSON.toJSONString(dto.getScenes()));
        cfg.setSilentPeriods(JSON.toJSONString(dto.getSilentPeriods()));
        cfg.setTemplates(JSON.toJSONString(dto.getTemplates()));
        cfg.setReceivers(JSON.toJSONString(dto.getReceivers()));
        if(cfg.getId()==null){
            if(configMapper.insert(cfg)!=1) throw new BusinessException(409,"保存失败");
        }else{
            if(configMapper.updateById(cfg)!=1) throw new BusinessException(409,"配置已变化，请刷新");
        }
        audit.record("通知偏好", "UPDATE", "保存配置 #" + cfg.getId());
        return true;
    }

    @Override
    @Transactional
    public boolean resetDefault() {
        var cfg = configMapper.selectOne(new LambdaQueryWrapper<PreferenceConfig>().orderByAsc(PreferenceConfig::getId).last("LIMIT 1 FOR UPDATE"));
        if (cfg == null) {
            audit.record("通知偏好", "RESET", "全局配置（默认）");
            return true;
        }
        // 空数组表示加载默认设置。重置不移除已登记的联系人。
        cfg.setChannels("[]");
        cfg.setLevelFiters("[]");
        cfg.setScenes("[]");
        cfg.setSilentPeriods("null");
        cfg.setTemplates("[]");
        if (configMapper.updateById(cfg)!=1) throw new BusinessException(409,"配置已变化，请刷新");
        audit.record("通知偏好", "RESET", "恢复配置 #" + cfg.getId());
        return true;
    }

    @Override
    public String testPush(TestPushDTO dto) {
        if (!CHANNELS.contains(dto.getChannel())) throw new BusinessException(400,"未知渠道");
        if (!"app".equalsIgnoreCase(dto.getChannel())) {
            String channel = dto.getChannel().toUpperCase(java.util.Locale.ROOT);
            long actor = LoginUserUtil.getUserId();
            String recipient = db.queryForObject("""
                    SELECT CASE ? WHEN 'EMAIL' THEN email WHEN 'WECHAT' THEN CONCAT('user:',id) ELSE phone END
                    FROM user WHERE id=? AND deleted=0 AND status='active'
                    """,String.class,channel,actor);
            String key="test:"+java.util.UUID.randomUUID();
            var outcome=gateway.send(channel,recipient,dto.getContent(),key);
            audit.write(actor,"推送日志","TEST",key+" "+channel+" "+outcome.status(),outcome.status());
            return outcome.status();
        }
        Notification item = new Notification();
        item.setUserId(LoginUserUtil.getUserId());
        item.setTitle("通知渠道测试");
        item.setType("SYSTEM");
        item.setContent(dto.getContent());
        item.setRead(false);
        if (notifications.insert(item)!=1) throw new BusinessException(500,"站内投递失败");
        return "SENT";
    }
}
