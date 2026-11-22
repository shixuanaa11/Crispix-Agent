package com.jd.genie.data.Service.impl;

import com.jd.genie.data.Service.MessageTaskService;
import com.jd.genie.data.entity.MessageTask;
import com.mybatisflex.spring.service.impl.ServiceImpl;

import com.jd.genie.data.mapper.MessageTaskMapper;
import org.springframework.stereotype.Service;

/**
 * task 消息载荷 服务层实现。
 *
 * @author axuan
 */
@Service
public class MessageTaskServiceImpl extends ServiceImpl<MessageTaskMapper, MessageTask>  implements MessageTaskService {

}
