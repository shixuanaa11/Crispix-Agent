package com.jd.genie.data.Service.impl;

import com.jd.genie.data.Service.MessageToolService;
import com.jd.genie.data.entity.MessageTool;
import com.mybatisflex.spring.service.impl.ServiceImpl;

import com.jd.genie.data.mapper.MessageToolMapper;
import org.springframework.stereotype.Service;

/**
 * 统一工具消息载荷（融合工具返回与文件/图片等） 服务层实现。
 *
 * @author axuan
 */
@Service
public class MessageToolServiceImpl extends ServiceImpl<MessageToolMapper, MessageTool>  implements MessageToolService {

}
