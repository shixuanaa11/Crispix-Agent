package com.jd.genie.data.Service.impl;

import com.jd.genie.data.Service.MessageSkillService;
import com.jd.genie.data.entity.MessageSkill;
import com.jd.genie.data.mapper.MessageSkillMapper;
import com.mybatisflex.spring.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;

/**
 * Skill 消息载荷 服务层实现。
 */
@Service
public class MessageSkillServiceImpl extends ServiceImpl<MessageSkillMapper, MessageSkill> implements MessageSkillService {

}
