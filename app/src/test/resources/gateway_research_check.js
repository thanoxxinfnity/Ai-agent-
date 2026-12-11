// Runs the gateway's free research with a fake internet: DuckDuckGo refuses (202), Bing answers, Wikipedia and Google News add more.
const g = require(process.argv[2]);
const pages = {
  'html.duckduckgo.com': { status: 202, type: 'text/html', body: '<html>please wait</html>' },
  'lite.duckduckgo.com': { status: 202, type: 'text/html', body: '' },
  'www.bing.com/search': { status: 200, type: 'text/html', body: '<ol><li class="b_algo"><h2><a href="https://www.bing.com/ck/a?!&&p=x&u=a1aHR0cHM6Ly9rb3RsaW5sYW5nLm9yZy9kb2NzL3doYXRzbmV3MjMuaHRtbA&ntb=1">What&#39;s new in Kotlin 2.3</a></h2><div class="b_caption"><p>Kotlin 2.3 brings <strong>new</strong> features.</p></div></li></ol>' },
  'en.wikipedia.org/w/api.php': { status: 200, type: 'application/json', body: JSON.stringify({ query: { search: [{ title: 'Kotlin (programming language)', snippet: 'A <span>language</span>' }] } }) },
  'news.google.com': { status: 200, type: 'application/xml', body: '<rss><channel><item><title>Old news</title><link>https://news.google.com/rss/articles/a</link><pubDate>Mon, 01 Jan 2024 10:00:00 GMT</pubDate><source>Old</source></item><item><title>Kotlin 2.3 released</title><link>https://news.google.com/rss/articles/b</link><pubDate>Tue, 16 Dec 2025 10:00:00 GMT</pubDate><source>Blog</source></item></channel></rss>' },
  'www.bing.com/news': { status: 200, type: 'application/xml', body: '<rss></rss>' },
  'kotlinlang.org': { status: 200, type: 'text/html', body: '<html><body><nav>menu</nav><p>Kotlin 2.3 adds an unused return value checker and new features for Kotlin Multiplatform developers in this release.</p><p>Unrelated paragraph about cookies and privacy settings on this website, long enough to count.</p><script>evil()</script></body></html>' },
  'en.wikipedia.org/wiki': { status: 200, type: 'text/html', body: '<p>Kotlin is a cross-platform, statically typed, general-purpose high-level programming language with type inference.</p>' },
};
const urls = [];
globalThis.fetch = async (url, init) => {
  urls.push(String(url));
  const key = Object.keys(pages).find((k) => String(url).includes(k));
  if (!key) return new Response('{}', { status: 200, headers: { 'content-type': 'application/json' } });
  const p = pages[key];
  return new Response(p.body, { status: p.status, headers: { 'content-type': p.type } });
};
(async () => {
  const out = {};
  out.ddg = g.parseDdg('<a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fnodejs.org%2Fen&amp;rut=x">Node.js &amp; you</a><a class="result__snippet" href="#">Run <b>JS</b> anywhere</a>');
  out.rss = g.parseRss(pages['news.google.com'].body, 10).map((x) => x.title);
  out.research = await g.research("What's new in Kotlin 2.3 latest", '');
  out.search = await g.webSearch('kotlin 2.3 latest', '');
  out.urls = urls;
  console.log(JSON.stringify(out));
  process.exit(0);
})();
