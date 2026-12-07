'use client';

import React, { useEffect, useMemo, useRef, useState } from 'react';
import GlassFolder, {
  ART_PRESET_NAMES,
  GLASS_FOLDER_CSS,
  hashString,
} from './GlassFolder';
import {
  formatRelativeTime,
  getProjectId,
  getProjectImageCount,
  getProjectTag,
  getProjectTitle,
} from './projectUtils';

const DEFAULT_FOLDER_WIDTH = 320;
const MAX_FOLDER_WIDTH = 340;
const MIN_FOLDER_WIDTH = 240;

export function RecentProjectCardStyles() {
  return (
    <style jsx global>{`
      ${GLASS_FOLDER_CSS}

      .project-grid {
        display: grid;
        grid-template-columns: repeat(3, minmax(0, 1fr));
        gap: 32px 24px;
        justify-items: center;
        align-items: start;
        padding-top: 12px;
      }

      .project-folder-cell {
        position: relative;
        width: 100%;
        display: flex;
        justify-content: center;
      }

      .project-folder-cell:hover,
      .project-folder-cell:focus-within {
        z-index: 20;
      }

      .project-folder-cell:has(.gf-root[data-open]) {
        z-index: 30;
      }

      @media (max-width: 960px) {
        .project-grid {
          grid-template-columns: repeat(2, minmax(0, 1fr));
          gap: 28px 20px;
        }
      }

      @media (max-width: 580px) {
        .project-grid {
          grid-template-columns: 1fr;
          gap: 24px;
        }
      }
    `}</style>
  );
}

function buildFolderFiles(project, { title, tag, imageCount, timeText, secondaryArt, tertiaryArt }) {
  const briefSheet = {
    name: '项目概览',
    meta: timeText || `${imageCount} 张图像`,
  };

  if (Array.isArray(project.images) && project.images.length > 0) {
    const imageSheets = project.images.slice(0, 3).map((item, idx) => {
      const url = typeof item === 'string' ? item : item?.imageUrl || item?.url;
      const name = (typeof item === 'object' && item?.name) || `${title} #${idx + 1}`;
      return {
        name,
        meta: idx === 0 ? '点击进入项目' : tag,
        ...(url ? { image: url } : { art: idx % 2 === 0 ? secondaryArt : tertiaryArt }),
      };
    });
    return [briefSheet, ...imageSheets];
  }

  return [
    briefSheet,
    {
      name: `${tag} · 灵感画板`,
      meta: `${imageCount} 张图像`,
      art: secondaryArt,
    },
    {
      name: title,
      meta: '点击进入项目',
      ...(project.imageUrl ? { image: project.imageUrl } : { art: tertiaryArt }),
    },
  ];
}

export default function RecentProjectCard({ project, index, onClick }) {
  const cellRef = useRef(null);
  const [folderWidth, setFolderWidth] = useState(DEFAULT_FOLDER_WIDTH);

  useEffect(() => {
    const el = cellRef.current;
    if (!el || typeof ResizeObserver === 'undefined') return;

    const updateWidth = () => {
      const next = Math.min(
        MAX_FOLDER_WIDTH,
        Math.max(MIN_FOLDER_WIDTH, Math.floor(el.getBoundingClientRect().width)),
      );
      setFolderWidth((prev) => (prev === next ? prev : next));
    };

    updateWidth();
    const ro = new ResizeObserver(updateWidth);
    ro.observe(el);
    return () => ro.disconnect();
  }, []);

  const projectId = getProjectId(project);
  const title = getProjectTitle(project);
  const imageCount = getProjectImageCount(project);
  const tag = getProjectTag(project, index);
  const timeText = formatRelativeTime(project.createTime);

  const primaryArt = ART_PRESET_NAMES[index % ART_PRESET_NAMES.length];
  const secondaryArt = ART_PRESET_NAMES[(index + 1) % ART_PRESET_NAMES.length];
  const tertiaryArt = ART_PRESET_NAMES[(index + 2) % ART_PRESET_NAMES.length];

  const seed = useMemo(() => {
    const raw = projectId ? String(projectId) : `${title}-${index}`;
    return (hashString(raw) % 997) + 1;
  }, [projectId, title, index]);

  const files = useMemo(
    () =>
      buildFolderFiles(project, {
        title,
        tag,
        imageCount,
        timeText,
        secondaryArt,
        tertiaryArt,
      }),
    [project, title, tag, imageCount, timeText, secondaryArt, tertiaryArt],
  );

  const metaLine = `${tag} · ${imageCount} 张图像`;

  const menu = useMemo(
    () => [
      {
        label: '进入项目',
        onSelect: () => onClick?.(),
      },
    ],
    [onClick],
  );

  return (
    <div
      ref={cellRef}
      className="project-folder-cell"
      onDoubleClick={() => onClick?.()}
    >
      <GlassFolder
        label={title}
        meta={metaLine}
        tone="light"
        art={primaryArt}
        seed={seed}
        image={project.imageUrl || undefined}
        files={files}
        action="more"
        menu={menu}
        width={folderWidth}
        appear
        appearDelay={Math.min(index, 5) * 70}
        onFileSelect={() => onClick?.()}
      />
    </div>
  );
}
