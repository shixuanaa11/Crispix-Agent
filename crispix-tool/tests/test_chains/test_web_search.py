import pytest
from unittest.mock import AsyncMock, MagicMock, patch
from src.chains.web_search import WebSearchChain
from src.providers.base import SearchResult, SearchResponse


def make_provider(name: str, results=None, raise_exc=None, delay: float = 0):
    p = MagicMock()
    p.name = name
    if raise_exc:
        p.search_web = AsyncMock(side_effect=raise_exc)
    elif delay:
        import asyncio
        async def delayed_search(*args, **kwargs):
            await asyncio.sleep(delay)
            return results or []
        p.search_web = AsyncMock(side_effect=delayed_search)
    else:
        p.search_web = AsyncMock(return_value=results or [])
    return p


@pytest.fixture(autouse=True)
def clear_cache():
    from src.config.cache import cache
    cache.clear()
    yield
    cache.clear()


@pytest.mark.asyncio
async def test_first_provider_wins():
    """优先级最高的 Provider 返回结果，后面的不调用"""
    results = [SearchResult(title="T", url="u", snippet="s", source="aliyun_web")]
    aliyun = make_provider("aliyun_web", results=results)
    volcengine = make_provider("volcengine", results=[])
    tavily = make_provider("tavily", results=[])

    chain = WebSearchChain(providers=[(aliyun, 10.0), (volcengine, 10.0), (tavily, 8.0)])
    resp = await chain.search("hello")

    assert resp.provider_used == "aliyun_web"
    assert len(resp.results) == 1
    assert resp.fallback_triggered is False
    assert volcengine.search_web.call_count == 0
    assert tavily.search_web.call_count == 0


@pytest.mark.asyncio
async def test_fallback_when_first_fails():
    """第一个 Provider 失败，降级到第二个"""
    results = [SearchResult(title="T", url="u", snippet="s", source="volcengine")]
    aliyun = make_provider("aliyun_web", raise_exc=RuntimeError("fail"))
    volcengine = make_provider("volcengine", results=results)
    tavily = make_provider("tavily", results=[])

    chain = WebSearchChain(providers=[(aliyun, 10.0), (volcengine, 10.0), (tavily, 8.0)])
    resp = await chain.search("hello")

    assert resp.provider_used == "volcengine"
    assert resp.fallback_triggered is True


@pytest.mark.asyncio
async def test_fallback_through_multiple_providers():
    """前两个失败，第三个成功"""
    results = [SearchResult(title="F", url="u", snippet="s", source="tavily")]
    aliyun = make_provider("aliyun_web", raise_exc=RuntimeError("fail"))
    volcengine = make_provider("volcengine", raise_exc=RuntimeError("fail"))
    tavily = make_provider("tavily", results=results)

    chain = WebSearchChain(providers=[(aliyun, 10.0), (volcengine, 10.0), (tavily, 8.0)])
    resp = await chain.search("hello")

    assert resp.provider_used == "tavily"
    assert resp.fallback_triggered is True


@pytest.mark.asyncio
async def test_all_fail_returns_empty():
    """全部失败返回空结果"""
    aliyun = make_provider("aliyun_web", raise_exc=RuntimeError("fail"))
    volcengine = make_provider("volcengine", raise_exc=RuntimeError("fail"))
    tavily = make_provider("tavily", raise_exc=RuntimeError("fail"))

    chain = WebSearchChain(providers=[(aliyun, 10.0), (volcengine, 10.0), (tavily, 8.0)])
    resp = await chain.search("hello")

    assert resp.results == []
    assert resp.provider_used == "none"
    assert resp.fallback_triggered is True


@pytest.mark.asyncio
async def test_search_cached_result():
    """缓存命中，不重复调用 Provider"""
    results = [SearchResult(title="T", url="u", snippet="s", source="aliyun_web")]
    aliyun = make_provider("aliyun_web", results=results)
    volcengine = make_provider("volcengine", results=[])

    chain = WebSearchChain(providers=[(aliyun, 10.0), (volcengine, 10.0)])
    resp1 = await chain.search("hello")
    resp2 = await chain.search("hello")

    assert resp1 is resp2
    assert aliyun.search_web.call_count == 1


@pytest.mark.asyncio
async def test_empty_result_is_not_failure():
    """Provider 正常返回空结果，不算失败，不降级"""
    aliyun = make_provider("aliyun_web", results=[])
    volcengine = make_provider("volcengine", results=[])

    chain = WebSearchChain(providers=[(aliyun, 10.0), (volcengine, 10.0)])
    resp = await chain.search("nothing")

    assert resp.provider_used == "aliyun_web"
    assert resp.results == []
    assert resp.fallback_triggered is False
    assert volcengine.search_web.call_count == 0


@pytest.mark.asyncio
async def test_provider_timeout_triggers_fallback():
    """Provider 超时触发降级"""
    aliyun = make_provider("aliyun_web", raise_exc=TimeoutError())
    results = [SearchResult(title="T", url="u", snippet="s", source="volcengine")]
    volcengine = make_provider("volcengine", results=results)

    chain = WebSearchChain(providers=[(aliyun, 10.0), (volcengine, 10.0)])
    resp = await chain.search("hello")

    assert resp.provider_used == "volcengine"
    assert resp.fallback_triggered is True