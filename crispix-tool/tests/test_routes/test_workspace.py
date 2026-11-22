"""AGS 工作区路由测试。"""

from unittest.mock import patch

from fastapi.testclient import TestClient

from src.main import app

client = TestClient(app)


@patch("src.routes.workspace.sm.write_file", return_value="文件写入成功: hello.txt")
def test_workspace_write(mock_write):
    resp = client.post(
        "/write",
        json={"workspaceId": "sess-1", "relativeFilePath": "hello.txt", "content": "hi"},
    )
    assert resp.status_code == 200
    assert resp.json()["success"] is True
    mock_write.assert_called_once_with("sess-1", "hello.txt", "hi")


@patch("src.routes.workspace.sm.read_file", return_value="content")
def test_workspace_read(mock_read):
    resp = client.post(
        "/read",
        json={"workspaceId": "sess-1", "relativeFilePath": "a.md"},
    )
    assert resp.json()["success"] is True
    assert resp.json()["result"] == "content"


def test_workspace_health_route():
    resp = client.get("/workspace/health")
    assert resp.status_code == 200
    assert "mount_path" in resp.json()
