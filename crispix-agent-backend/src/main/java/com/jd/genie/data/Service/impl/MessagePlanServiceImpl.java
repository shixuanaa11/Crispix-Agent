package com.jd.genie.data.Service.impl;

import com.jd.genie.data.entity.MessagePlan;
import com.mybatisflex.spring.service.impl.ServiceImpl;

import com.jd.genie.data.mapper.MessagePlanMapper;
import com.jd.genie.data.Service.MessagePlanService;
import org.springframework.stereotype.Service;

/**
 * plan 消息载荷 服务层实现。
 *
 * @author axuan
 */
@Service
public class MessagePlanServiceImpl extends ServiceImpl<MessagePlanMapper, MessagePlan>  implements MessagePlanService{

}
