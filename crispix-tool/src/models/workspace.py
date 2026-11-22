"""AGS 工作区 API 请求/响应模型（与 Java AgsSidecarClient 契约对齐）。"""

from __future__ import annotations

from typing import Any

from pydantic import BaseModel, Field, model_validator


class WorkspaceFileRequest(BaseModel):
    workspace_id: str = Field(default="", alias="workspaceId")
    app_id: str | int | None = Field(default=None, alias="appId")
    relative_file_path: str = Field(alias="relativeFilePath")

    model_config = {"populate_by_name": True}

    @model_validator(mode="after")
    def resolve_workspace_id(self) -> "WorkspaceFileRequest":
        if not self.workspace_id and self.app_id is not None:
            self.workspace_id = str(self.app_id)
        if not self.workspace_id:
            raise ValueError("workspaceId 或 appId 必填")
        return self


class ReadRequest(WorkspaceFileRequest):
    pass


class WriteRequest(WorkspaceFileRequest):
    content: str = ""


class ModifyRequest(WorkspaceFileRequest):
    old_content: str = Field(alias="oldContent")
    new_content: str = Field(alias="newContent")


class DeleteRequest(WorkspaceFileRequest):
    pass


class ListRequest(BaseModel):
    workspace_id: str = Field(default="", alias="workspaceId")
    app_id: str | int | None = Field(default=None, alias="appId")
    relative_dir_path: str = Field(default="", alias="relativeDirPath")

    model_config = {"populate_by_name": True}

    @model_validator(mode="after")
    def resolve_workspace_id(self) -> "ListRequest":
        if not self.workspace_id and self.app_id is not None:
            self.workspace_id = str(self.app_id)
        if not self.workspace_id:
            raise ValueError("workspaceId 或 appId 必填")
        return self


class ExecRequest(BaseModel):
    workspace_id: str = Field(default="", alias="workspaceId")
    app_id: str | int | None = Field(default=None, alias="appId")
    command: str

    model_config = {"populate_by_name": True}

    @model_validator(mode="after")
    def resolve_workspace_id(self) -> "ExecRequest":
        if not self.workspace_id and self.app_id is not None:
            self.workspace_id = str(self.app_id)
        if not self.workspace_id:
            raise ValueError("workspaceId 或 appId 必填")
        return self


class BuildRequest(BaseModel):
    workspace_id: str = Field(default="", alias="workspaceId")
    app_id: str | int | None = Field(default=None, alias="appId")

    model_config = {"populate_by_name": True}

    @model_validator(mode="after")
    def resolve_workspace_id(self) -> "BuildRequest":
        if not self.workspace_id and self.app_id is not None:
            self.workspace_id = str(self.app_id)
        if not self.workspace_id:
            raise ValueError("workspaceId 或 appId 必填")
        return self


class MaterializeRequest(BaseModel):
    workspace_id: str = Field(default="", alias="workspaceId")
    app_id: str | int | None = Field(default=None, alias="appId")
    sub_path: str = Field(default="", alias="subPath")

    model_config = {"populate_by_name": True}

    @model_validator(mode="after")
    def resolve_workspace_id(self) -> "MaterializeRequest":
        if not self.workspace_id and self.app_id is not None:
            self.workspace_id = str(self.app_id)
        if not self.workspace_id:
            raise ValueError("workspaceId 或 appId 必填")
        return self


class WorkspaceApiResponse(BaseModel):
    success: bool
    result: str | dict[str, Any] | None = None
    error: str | None = None


class MaterializeResponse(BaseModel):
    success: bool
    files: list[dict[str, str]] = Field(default_factory=list)
    error: str | None = None
