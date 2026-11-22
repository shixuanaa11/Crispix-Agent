package com.jd.genie.data.Service.impl;

import com.jd.genie.data.Service.MessageToolThoughtService;
import com.jd.genie.data.entity.MessageToolThought;
import com.mybatisflex.spring.service.impl.ServiceImpl;

import com.jd.genie.data.mapper.MessageToolThoughtMapper;
import org.springframework.stereotype.Service;

/**
 * tool_thought 思考内容 服务层实现。
 *
 * @author axuan
 */
@Service
public class MessageToolThoughtServiceImpl extends ServiceImpl<MessageToolThoughtMapper, MessageToolThought>  implements MessageToolThoughtService {

}
