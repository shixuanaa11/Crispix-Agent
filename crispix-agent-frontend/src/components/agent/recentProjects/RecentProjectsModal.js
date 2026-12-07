'use client';

import React, { useCallback, useEffect, useState } from 'react';
import { Modal, Pagination, Spin } from 'antd';
import { getRecentProjects } from '@/api/app';
import RecentProjectCard from './RecentProjectCard';
import { getProjectId, MODAL_PAGE_SIZE, parseProjectsResponse } from './projectUtils';

export default function RecentProjectsModal({ open, onClose, onProjectClick }) {
  const [projects, setProjects] = useState([]);
  const [loading, setLoading] = useState(false);
  const [pagination, setPagination] = useState({
    current: 1,
    pageSize: MODAL_PAGE_SIZE,
    total: 0,
  });

  const fetchProjects = useCallback(async (current = 1, size = MODAL_PAGE_SIZE) => {
    try {
      setLoading(true);
      const response = await getRecentProjects(current, size);
      const { projects: nextProjects, total } = parseProjectsResponse(response);
      setProjects(nextProjects);
      setPagination({ current, pageSize: size, total });
    } catch (error) {
      console.error('获取最近项目失败:', error);
      setProjects([]);
      setPagination((prev) => ({ ...prev, total: 0 }));
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    if (open) {
      fetchProjects(1, MODAL_PAGE_SIZE);
    }
  }, [open, fetchProjects]);

  const handlePageChange = useCallback((page, pageSize) => {
    fetchProjects(page, pageSize);
  }, [fetchProjects]);

  const showPagination = pagination.total > pagination.pageSize;

  return (
    <>
      <style jsx global>{`
        .recent-projects-modal-body-scroll {
          scrollbar-width: thin;
          scrollbar-color: #cbd5e1 transparent;
        }

        .recent-projects-modal-body-scroll::-webkit-scrollbar {
          width: 6px;
        }

        .recent-projects-modal-body-scroll::-webkit-scrollbar-thumb {
          background: #cbd5e1;
          border-radius: 999px;
        }

        .recent-projects-modal-body-scroll::-webkit-scrollbar-track {
          background: transparent;
        }

        .recent-projects-modal-footer {
          display: flex;
          justify-content: flex-end;
          width: 100%;
          padding: 4px 0 0;
        }

        .recent-projects-modal-stats {
          margin: 0 0 20px;
          font-size: 14px;
          color: oklch(0.55 0.03 260);
        }

        .recent-projects-modal-loading {
          display: flex;
          justify-content: center;
          align-items: center;
          min-height: 240px;
        }
      `}</style>

      <Modal
        title="最近项目"
        open={open}
        onCancel={onClose}
        width={1180}
        centered
        destroyOnClose
        classNames={{ body: 'recent-projects-modal-body-scroll' }}
        styles={{
          content: {
            borderRadius: 24,
            overflow: 'hidden',
            maxHeight: 'calc(100vh - 80px)',
            display: 'flex',
            flexDirection: 'column',
          },
          body: {
            flex: 1,
            overflowY: 'auto',
            maxHeight: showPagination ? 'calc(100vh - 260px)' : 'calc(100vh - 200px)',
            paddingTop: 20,
            paddingBottom: 24,
          },
          footer: {
            marginTop: 0,
            padding: '12px 24px 20px',
            borderTop: '1px solid oklch(0.92 0.01 250)',
            textAlign: 'right',
          },
        }}
        footer={
          showPagination ? (
            <div className="recent-projects-modal-footer">
              <Pagination
                current={pagination.current}
                pageSize={pagination.pageSize}
                total={pagination.total}
                onChange={handlePageChange}
                showSizeChanger={false}
            
                showTotal={(total, range) => `第 ${range[0]}-${range[1]} 条，共 ${total} 条`}
              />
            </div>
          ) : null
        }
      >
        {loading ? (
          <div className="recent-projects-modal-loading">
            <Spin size="large" />
          </div>
        ) : (
          <>
            <p className="recent-projects-modal-stats">共 {pagination.total} 条</p>
            <div className="project-grid">
              {projects.map((project, index) => (
                <RecentProjectCard
                  key={getProjectId(project) || index}
                  project={project}
                  index={index}
                  onClick={() => onProjectClick?.(getProjectId(project))}
                />
              ))}
            </div>
          </>
        )}
      </Modal>
    </>
  );
}
