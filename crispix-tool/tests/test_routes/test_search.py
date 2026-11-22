import pytest
from httpx import AsyncClient, ASGITransport
from unittest.mock import AsyncMock, MagicMock
from src.main import app
from src.providers.base import SearchResult, SearchResponse as InternalSearchResponse
from src.dependencies import get_web_search_chain, get_image_search_chain, get_fetch_chain


def make_mock_chain(results=None, raise_exc=None):
    chain = MagicMock()
    if raise_exc:
        chain.search = AsyncMock(side_effect=raise_exc)
        chain.fetch = AsyncMock(side_effect=raise_exc)
    else:
        internal_resp = InternalSearchResponse(
            results=results or [],
            provider_used="mock",
            fallback_triggered=False,
            latency_ms=10.0,
        )
        chain.search = AsyncMock(return_value=internal_resp)
        chain.fetch = AsyncMock(return_value=internal_resp)
    return chain


@pytest.fixture(autouse=True)
def clear_overrides():
    yield
    app.dependency_overrides.clear()


@pytest.mark.asyncio
async def test_web_search_ok():
    mock_chain = make_mock_chain(results=[
        SearchResult(title="T", url="https://x.com", snippet="S", source="mock"),
    ])
    app.dependency_overrides[get_web_search_chain] = lambda: mock_chain

    async with AsyncClient(
        transport=ASGITransport(app=app), base_url="http://test",
    ) as client:
        resp = await client.post("/api/v1/search/web", json={"query": "hello"})

    assert resp.status_code == 200
    data = resp.json()
    assert data["provider_used"] == "mock"
    assert len(data["results"]) == 1
    assert data["results"][0]["title"] == "T"


@pytest.mark.asyncio
async def test_web_search_all_fail_returns_empty():
    empty_resp = InternalSearchResponse(
        results=[], provider_used="none", fallback_triggered=True, latency_ms=0.0,
    )
    mock_chain = MagicMock()
    mock_chain.search = AsyncMock(return_value=empty_resp)
    app.dependency_overrides[get_web_search_chain] = lambda: mock_chain

    async with AsyncClient(
        transport=ASGITransport(app=app), base_url="http://test",
    ) as client:
        resp = await client.post("/api/v1/search/web", json={"query": "hello"})

    assert resp.status_code == 200
    data = resp.json()
    assert data["results"] == []
    assert data["provider_used"] == "none"


@pytest.mark.asyncio
async def test_image_search_ok():
    mock_chain = make_mock_chain(results=[
        SearchResult(title="Img", url="https://img.com/1.jpg", snippet="", source="aliyun"),
    ])
    app.dependency_overrides[get_image_search_chain] = lambda: mock_chain

    async with AsyncClient(
        transport=ASGITransport(app=app), base_url="http://test",
    ) as client:
        resp = await client.post("/api/v1/search/image", json={
            "image_url": "https://example.com/photo.jpg",
            "description": "find similar",
        })

    assert resp.status_code == 200
    assert resp.json()["results"][0]["source"] == "aliyun"


@pytest.mark.asyncio
async def test_fetch_ok():
    mock_chain = make_mock_chain(results=[
        SearchResult(title="Page", url="https://page.com", snippet="Content", source="firecrawl"),
    ])
    app.dependency_overrides[get_fetch_chain] = lambda: mock_chain

    async with AsyncClient(
        transport=ASGITransport(app=app), base_url="http://test",
    ) as client:
        resp = await client.post("/api/v1/search/fetch", json={"url": "https://page.com"})

    assert resp.status_code == 200
    assert resp.json()["provider_used"] == "mock"


@pytest.mark.asyncio
async def test_health():
    async with AsyncClient(
        transport=ASGITransport(app=app), base_url="http://test",
    ) as client:
        resp = await client.get("/health")
    assert resp.status_code == 200
    assert resp.json()["status"] == "ok"