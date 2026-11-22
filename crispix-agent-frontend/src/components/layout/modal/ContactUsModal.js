'use client';

import { Modal } from 'antd';

const CONTACT_QR_URL =
  'https://cos.crispix.fun//b53567deefcd4d7984d6b7d482cbc6bf/2026-02-19_k8jatvxy9o64tryg.jpg';

const ContactUsModal = ({ open, onClose }) => {
  return (
    <Modal
      title="联系我们"
      open={open}
      onCancel={onClose}
      footer={null}
      width={600}
      centered
      destroyOnClose
    >
      <div className="py-4 text-center">
        <p className="text-gray-600 text-base mb-8 leading-relaxed">
          如有问题或技术交流等意向，欢迎通过下方二维码联系站长
        </p>

        <div className="flex justify-center">
          <img
            src={CONTACT_QR_URL}
            alt="联系管理员二维码"
            className="w-96 h-96 object-contain border border-gray-200 rounded-lg"
          />
        </div>
      </div>
    </Modal>
  );
};

export default ContactUsModal;
