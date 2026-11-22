from src.ags import sandbox_manager as sm
from src.config.settings import settings

print("key len", len(settings.e2b_api_key))

ws = "direct-test-001"
print("write:", sm.write_file(ws, "hello.txt", "hello direct"))
print("read:", sm.read_file(ws, "hello.txt"))
print("exec:", sm.exec_command(ws, "python3 -c \"print(open('hello.txt').read())\""))

from fastapi.testclient import TestClient
from src.main import app

client = TestClient(app)
r = client.post(
    "/write",
    json={
        "workspaceId": "http-test-001",
        "relativeFilePath": "hello.txt",
        "content": "hello via http",
    },
)
print("http write", r.status_code, r.json())
