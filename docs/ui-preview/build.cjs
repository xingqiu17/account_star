// 在本目录运行 node build.cjs，生成可单独打开的网页。
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");
const assert = require("node:assert/strict");
const read = name => fs.readFileSync(path.join(__dirname, name), "utf8").replace(/\r\n/g, "\n");
const css = read("preview.css");
const code = ["icons.js", "art.js", "preview.js"].map(read).join("\n");
const script = `(() => {
"use strict";
${code}
document.body.classList.add("ready");
})();`;
assert(!/<\/script/i.test(script));
const titles = ["暖极简对比", "晴川", "纸笺", "奶油"];

function firstFrame(start) {
    const classList = {toggle(){}, add(){}};
    const nodes = {"#tools": {}, "#studio": {classList}};
    const document = {
        body: {dataset:{start}, classList},
        querySelector: s => nodes[s],
        querySelectorAll: () => [],
        addEventListener(){}
    };
    vm.runInNewContext(script, {
        document, matchMedia: () => ({matches:true, addEventListener(){}})
    });
    assert(nodes["#studio"].innerHTML.includes("本月支出"));
    return nodes;
}

["index", "sun", "paper", "cream"].forEach((name, start) => {
    const html = firstFrame(start);
    const result = `<!doctype html>
<html lang="zh-CN">
<head>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
    <title>记账星 · ${titles[start]}</title>
    <style>
${css}
    </style>
</head>
<body data-start="${start}">
    <div class="fallback">当前为静态预览。请用浏览器打开并启用 JavaScript 体验交互。</div>
    <header id="tools">${html["#tools"].innerHTML}</header>
    <main id="studio" class="${start ? "single" : ""}">${html["#studio"].innerHTML}</main>
    <div id="notice" role="status"></div>
    <script>
${script}
    </script>
</body>
</html>
`;
    assert(!/<(?:script|link|img)\b[^>]+(?:src|href)=/i.test(result));
    fs.writeFileSync(path.join(__dirname,name+".html"),result);
    console.log(name,Buffer.byteLength(result),"bytes");
});
