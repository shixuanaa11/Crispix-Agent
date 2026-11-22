package com.jd.genie.data.Service.impl;

import com.jd.genie.data.Service.MessageTaskSummaryService;
import com.jd.genie.data.entity.MessageTaskSummary;
import com.mybatisflex.spring.service.impl.ServiceImpl;

import com.jd.genie.data.mapper.MessageTaskSummaryMapper;
import org.springframework.stereotype.Service;

/**
 * task_summary 消息载荷 服务层实现。
 *
 * @author axuan
 */
@Service
public class MessageTaskSummaryServiceImpl extends ServiceImpl<MessageTaskSummaryMapper, MessageTaskSummary>  implements MessageTaskSummaryService {

}
