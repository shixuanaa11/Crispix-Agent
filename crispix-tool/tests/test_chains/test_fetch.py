import pytest
from unittest.mock import AsyncMock, MagicMock, patch
from src.chains.fetch import FetchChain
from src.providers.base import SearchResult, SearchResponse
from src.providers.firecrawl import FirecrawlProvider


@pytest.fixture(autouse=True)
def clear_cache():
    from src.config.cache import cache
    cache.clear()
    yield
    cache.clear()


@pytest.fixture
def mock_firecrawl():
    with patch("src.providers.firecrawl.FirecrawlApp"):
        provider = FirecrawlProvider(api_key="fc-test")
        provider.app.api_key = "fc-test"
        provider.scrape = AsyncMock(return_value={
            "metadata": {"title": "Test Page"},
            "markdown": "# Test\n\nContent",
        })
        provider.scrape_branding = AsyncMock(return_value={
            "primaryColor": "#ff0000",
        })
        return provider


@pytest.mark.asyncio
async def test_fetch_markdown(mock_firecrawl):
    chain = FetchChain(providers=[(mock_firecrawl, 10.0)])
    resp = await chain.fetch("https://example.com", mode="markdown")

    assert resp.provider_used == "firecrawl"
    assert len(resp.results) == 1
    assert resp.results[0].title == "Test Page"
    assert "Content" in resp.results[0].snippet


@pytest.mark.asyncio
async def test_fetch_branding(mock_firecrawl):
    chain = FetchChain(providers=[(mock_firecrawl, 10.0)])
    resp = await chain.fetch("https://example.com", mode="branding")

    assert resp.provider_used == "firecrawl"
    assert "#ff0000" in resp.results[0].snippet


@pytest.mark.asyncio
async def test_fetch_cached():
    with patch("src.providers.firecrawl.FirecrawlApp"):
        provider = FirecrawlProvider(api_key="fc-test")
        provider.scrape = AsyncMock(return_value={
            "metadata": {"title": "Cached Page"},
            "markdown": "Cached content",
        })
        chain = FetchChain(providers=[(provider, 10.0)])
        r1 = await chain.fetch("https://example.com")
        r2 = await chain.fetch("https://example.com")
        assert r1 is r2
        assert provider.scrape.call_count == 1
