import pytest
from unittest.mock import MagicMock, patch, AsyncMock


@pytest.fixture
def provider():
    with patch("src.providers.firecrawl.FirecrawlApp"):
        from src.providers.firecrawl import FirecrawlProvider
        p = FirecrawlProvider(api_key="fc-test")
        p.app.api_key = "fc-test"
        return p


@pytest.mark.asyncio
async def test_search_returns_result(provider):
    provider.app.scrape_url = MagicMock(return_value={
        "metadata": {"title": "Hello Page"},
        "markdown": "# Hello\n\nContent here.",
    })
    results = await provider.search("https://example.com")
    assert len(results) == 1
    assert results[0].title == "Hello Page"
    assert results[0].source == "firecrawl"
    assert "Content" in results[0].snippet


@pytest.mark.asyncio
async def test_search_empty_result(provider):
    provider.app.scrape_url = MagicMock(return_value=None)
    results = await provider.search("https://example.com")
    assert results == []


@pytest.mark.asyncio
async def test_health_check(provider):
    assert await provider.health_check() is True
