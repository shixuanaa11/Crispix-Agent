import request from "@/utils/request";

// 上传图片接口（改为 async/await）
export const uploadImage = async (file, onProgress) => {
  const formData = new FormData();
  formData.append('file', file);

  let lastPercent = 0;

  try {
    const data = await request.post('/upload/image', formData, {
      headers: { 'Content-Type': 'multipart/form-data' },
      onUploadProgress: (event) => {
        const total = Number(event?.total) || 0;
        const loaded = Number(event?.loaded) || 0;
        let percent = total ? Number(((loaded / total) * 100).toFixed(1)) : 0;
        if (percent >= 100) percent = 99; // 上传阶段最多 99%
        lastPercent = percent;
        onProgress?.({ loaded, total, percent, status: 'uploading' });
      },
    });

    onProgress?.({ percent: 100, status: 'done' });
    return data;
  } catch (err) {
    // 异常：保留最后进度，并明确标记错误状态与错误对象
    onProgress?.({ percent: lastPercent, status: 'error', error: err });
    throw err;
  }
};