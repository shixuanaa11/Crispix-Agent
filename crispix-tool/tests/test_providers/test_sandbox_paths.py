"""沙箱路径规范化与 read-tail 逻辑单元测试（不依赖 E2B）。"""

from src.providers.sandbox import normalize_sandbox_path, read_file_tail


def test_normalize_relative_path():
    assert normalize_sandbox_path("_workspace/events.jsonl") == (
        "/home/user/_workspace/events.jsonl"
    )


def test_normalize_absolute_path_unchanged():
    assert normalize_sandbox_path("/home/user/foo.txt") == "/home/user/foo.txt"


def test_read_file_tail_logic(monkeypatch):
    """read_file_tail 在文件存在时只返回末尾行。"""

    class FakeFiles:
        def exists(self, path: str) -> bool:
            return True

        def read(self, path: str) -> str:
            return "line1\nline2\nline3\n"

    class FakeSandbox:
        files = FakeFiles()

    monkeypatch.setattr(
        "src.providers.sandbox.get_or_create_sandbox",
        lambda session_id: FakeSandbox(),
    )

    content, count = read_file_tail("sess-1", "_workspace/offload/offload.jsonl", 2)
    assert count == 2
    assert content == "line2\nline3\n"
