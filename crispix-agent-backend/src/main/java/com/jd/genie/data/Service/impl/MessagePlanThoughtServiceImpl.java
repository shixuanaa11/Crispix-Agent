package com.jd.genie.data.Service.impl;

import com.jd.genie.data.entity.MessagePlanThought;
import com.mybatisflex.spring.service.impl.ServiceImpl;

import com.jd.genie.data.mapper.MessagePlanThoughtMapper;
import com.jd.genie.data.Service.MessagePlanThoughtService;
import org.springframework.stereotype.Service;

/**
 * plan_thought 思考内容 服务层实现。
 *
 * @author axuan
 */
@Service
public class MessagePlanThoughtServiceImpl extends ServiceImpl<MessagePlanThoughtMapper, MessagePlanThought>  implements MessagePlanThoughtService{

}
