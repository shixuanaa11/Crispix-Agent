'use client';

import {
  CARD_DOT_COLORS,
  CARD_GRADIENTS,
  formatRelativeTime,
  getProjectImageCount,
  getProjectTag,
  getProjectTitle,
} from './projectUtils';

export function RecentProjectCardStyles() {
  return (
    <style jsx global>{`
      .project-grid {
        display: grid;
        grid-template-columns: repeat(3, minmax(0, 1fr));
        gap: 24px;
      }

      .project-card {
        display: flex;
        flex-direction: column;
        width: 100%;
        padding: 0;
        border: 1px solid oklch(1 0 0 / 0.72);
        border-radius: 24px;
        background: rgba(255, 255, 255, 0.88);
        box-shadow: 0 16px 40px -24px oklch(0.4 0.08 250 / 0.22);
        overflow: hidden;
        cursor: pointer;
        text-align: left;
        transition: transform 0.2s ease, box-shadow 0.2s ease;
      }

      .project-card:hover {
        transform: translateY(-2px);
        box-shadow: 0 20px 48px -20px oklch(0.4 0.1 250 / 0.28);
      }

      .project-card-cover {
        position: relative;
        aspect-ratio: 16 / 10;
        overflow: hidden;
        border-radius: 18px;
        margin: 12px 12px 0;
      }

      .project-card-image {
        width: 100%;
        height: 100%;
        object-fit: cover;
        display: block;
      }

      .project-card-tag {
        position: absolute;
        top: 12px;
        left: 12px;
        display: inline-flex;
        align-items: center;
        gap: 6px;
        padding: 4px 10px;
        border-radius: 999px;
        background: rgba(255, 255, 255, 0.82);
        backdrop-filter: blur(8px);
        -webkit-backdrop-filter: blur(8px);
        font-size: 12px;
        font-weight: 500;
        color: oklch(0.35 0.04 260);
      }

      .project-card-body {
        display: flex;
        align-items: flex-end;
        justify-content: space-between;
        gap: 12px;
        padding: 16px 18px 18px;
      }

      .project-card-info {
        min-width: 0;
        flex: 1;
      }

      .project-card-title {
        margin-bottom: 6px;
        font-size: 16px;
        font-weight: 700;
        color: oklch(0.22 0.04 265);
        overflow: hidden;
        text-overflow: ellipsis;
        white-space: nowrap;
      }

      .project-card-meta {
        font-size: 13px;
        color: oklch(0.55 0.03 260);
      }

      .project-card-dots {
        display: flex;
        align-items: center;
        flex-shrink: 0;
      }

      .project-card-dots span {
        width: 22px;
        height: 22px;
        border-radius: 50%;
        border: 2px solid #fff;
        margin-left: -8px;
      }

      .project-card-dots span:first-child {
        margin-left: 0;
      }

      @media (max-width: 768px) {
        .project-grid {
          grid-template-columns: repeat(2, minmax(0, 1fr));
          gap: 16px;
        }
      }

      @media (max-width: 520px) {
        .project-grid {
          grid-template-columns: 1fr;
        }
      }
    `}</style>
  );
}

export default function RecentProjectCard({ project, index, onClick }) {
  const title = getProjectTitle(project);
  const gradient = CARD_GRADIENTS[index % CARD_GRADIENTS.length];
  const dotColors = CARD_DOT_COLORS[index % CARD_DOT_COLORS.length];
  const imageCount = getProjectImageCount(project);
  const tag = getProjectTag(project, index);
  const timeText = formatRelativeTime(project.createTime);

  return (
    <button type="button" className="project-card" onClick={onClick}>
      <div
        className="project-card-cover"
        style={project.imageUrl ? undefined : { background: gradient }}
      >
        {project.imageUrl ? (
          <img src={project.imageUrl} alt={title} className="project-card-image" />
        ) : null}
        <span className="project-card-tag">
          <svg width="12" height="12" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
            <path d="M12 2l1.8 5.4L19 9l-5.2 1.6L12 16l-1.8-5.4L5 9l5.2-1.6L12 2z" />
          </svg>
          {tag}
        </span>
      </div>
      <div className="project-card-body">
        <div className="project-card-info">
          <div className="project-card-title">{title}</div>
          <div className="project-card-meta">
            {timeText ? `${timeText} · ${imageCount} 张图像` : `${imageCount} 张图像`}
          </div>
        </div>
        <div className="project-card-dots" aria-hidden="true">
          {dotColors.map((color) => (
            <span key={color} style={{ background: color }} />
          ))}
        </div>
      </div>
    </button>
  );
}
