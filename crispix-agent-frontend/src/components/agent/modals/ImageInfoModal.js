import React from "react";
import { Modal, Typography, Image, Descriptions, Space } from "antd";
import {
  FileTextOutlined,
  DatabaseOutlined,
  ArrowsAltOutlined,
  BorderOutlined,
  VerticalAlignMiddleOutlined,
  SwapOutlined,
  FileImageOutlined,
  BgColorsOutlined,
} from "@ant-design/icons";
import { formatSize, toHexColor } from "@/utils";

const { Text } = Typography;

/**
 * 图片信息弹窗组件
 * @param {boolean} open - 是否显示
 * @param {Function} onClose - 关闭回调
 * @param {Object} imageObj - 图片对象 {url, name, picSize, picWidth, picHeight, picScale, picFormat, picColor}
 */
const ImageInfoModal = ({ open, onClose, imageObj }) => {
  if (!imageObj || !imageObj.url) {
    return null;
  }

  // 格式化文件大小
  const fileSize = formatSize(imageObj.picSize);
  
  // 格式化尺寸信息
  const dimensions = imageObj.picWidth && imageObj.picHeight
    ? `${imageObj.picWidth} × ${imageObj.picHeight} px`
    : (imageObj.picWidth ? `${imageObj.picWidth} px` : null) || 
      (imageObj.picHeight ? `${imageObj.picHeight} px` : null) || 
      "未知";

  return (
    <Modal
      title="图片信息"
      open={open}
      onCancel={onClose}
      onOk={onClose}
      okText="关闭"
      cancelButtonProps={{ style: { display: 'none' } }}
      width={560}
      styles={{
        body: {
          padding: '16px',
          maxHeight: '60vh',
          overflowY: 'auto',
        },
      }}
    >
      <Space orientation="vertical" size="middle" style={{ width: '100%' }}>
        {/* 图片预览 */}
        <div
          style={{
            textAlign: "center",
            padding: "12px",
            background: "#f5f5f5",
            borderRadius: "8px",
          }}
        >
          <Image
            src={imageObj.url}
            alt={imageObj.name || "图片"}
            style={{
              maxWidth: "100%",
              maxHeight: "160px",
              borderRadius: "4px",
            }}
            preview={{
              mask: "点击预览",
            }}
          />
        </div>

        {/* 图片详细信息 - 展示所有信息 */}
        <Descriptions
          column={2}
          bordered
          size="small"
          styles={{
            label: {
              width: "120px",
              fontWeight: 500,
              background: "#fafafa",
            },
          }}
        >
          <Descriptions.Item 
            label={
              <span>
                <FileTextOutlined style={{ marginRight: 8, color: '#1890ff' }} />
                图片名称
              </span>
            } 
            span={2}
          >
            <Text strong>{imageObj.name || "未命名"}</Text>
          </Descriptions.Item>

          <Descriptions.Item 
            label={
              <span>
                <DatabaseOutlined style={{ marginRight: 8, color: '#52c41a' }} />
                文件大小
              </span>
            }
          >
            <Text>{fileSize}</Text>
          </Descriptions.Item>

          <Descriptions.Item 
            label={
              <span>
                <ArrowsAltOutlined style={{ marginRight: 8, color: '#722ed1' }} />
                尺寸
              </span>
            }
          >
            <Text>{dimensions}</Text>
          </Descriptions.Item>

          <Descriptions.Item 
            label={
              <span>
                <BorderOutlined style={{ marginRight: 8, color: '#fa8c16' }} />
                宽度
              </span>
            }
          >
            <Text>{imageObj.picWidth ? `${imageObj.picWidth} px` : "未知"}</Text>
          </Descriptions.Item>

          <Descriptions.Item 
            label={
              <span>
                <VerticalAlignMiddleOutlined style={{ marginRight: 8, color: '#fa8c16' }} />
                高度
              </span>
            }
          >
            <Text>{imageObj.picHeight ? `${imageObj.picHeight} px` : "未知"}</Text>
          </Descriptions.Item>

          <Descriptions.Item 
            label={
              <span>
                <SwapOutlined style={{ marginRight: 8, color: '#eb2f96' }} />
                比例
              </span>
            }
          >
            <Text>{imageObj.picScale || "未知"}</Text>
          </Descriptions.Item>

          <Descriptions.Item 
            label={
              <span>
                <FileImageOutlined style={{ marginRight: 8, color: '#13c2c2' }} />
                格式
              </span>
            }
          >
            <Text strong>{imageObj.picFormat ? imageObj.picFormat.toUpperCase() : "未知"}</Text>
          </Descriptions.Item>

          <Descriptions.Item 
            label={
              <span>
                <BgColorsOutlined style={{ marginRight: 8, color: '#f5222d' }} />
                主色调
              </span>
            } 
            span={2}
          >
            {imageObj.picColor ? (
              <div
                style={{
                  display: "flex",
                  alignItems: "center",
                  gap: "12px",
                }}
              >
                <div
                  style={{
                    width: "32px",
                    height: "32px",
                    borderRadius: "4px",
                    backgroundColor: toHexColor(imageObj.picColor),
                    flexShrink: 0,
                  }}
                />     
                <Text code style={{ fontSize: '14px' }}> { imageObj.picColor ? toHexColor(imageObj.picColor) : '-' }</Text>
              </div>
            ) : (
              <Text type="secondary">未知</Text>
            )}
          </Descriptions.Item>
        </Descriptions>
      </Space>
    </Modal>
  );
};

export default ImageInfoModal;
