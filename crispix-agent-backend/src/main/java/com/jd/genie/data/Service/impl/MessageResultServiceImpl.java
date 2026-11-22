package com.jd.genie.data.Service.impl;

import com.jd.genie.data.Service.MessageResultService;
import com.jd.genie.data.entity.MessageResult;
import com.mybatisflex.spring.service.impl.ServiceImpl;

import com.jd.genie.data.mapper.MessageResultMapper;
import org.springframework.stereotype.Service;

/**
 * 最终结果消息载荷 服务层实现。
 *
 * @author axuan
 */
@Service
public class MessageResultServiceImpl extends ServiceImpl<MessageResultMapper, MessageResult>  implements MessageResultService {

}
