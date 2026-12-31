import { execFileSync } from "node:child_process";
import { existsSync, readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

process.chdir(fileURLToPath(new URL("../", import.meta.url)));
const errors = [];

const VENDORED_PREFIXES = [
  "app/src/main/cpp/llama.cpp/",
  "sdnative/src/main/cpp/stable-diffusion.cpp/",
  "THIRD_PARTY_LICENSES/",
  "node_modules/",
  "build/",
  ".build/",
];

const LINE_CAPS = [
  { match: file => file === "AGENTS.md", max: 80 },
  { match: file => file === "docs/ARCHITECTURE.md", max: 200 },
  { match: file => /^docs\/features\/0\d-.*\.md$/.test(file), max: 120 },
];

function isVendored(file) {
  return VENDORED_PREFIXES.some(prefix => file.startsWith(prefix))
    || /(^|\/)(node_modules|build|\.build|\.gradle)\//.test(file);
}

function checkLf(file, text, requireSingleTrailingLf = false) {
  if (text.includes("\r")) {
    errors.push(`${file} 包含 CR (请统一使用 LF)`);
  }
  if (requireSingleTrailingLf) {
    if (!text.endsWith("\n") || /\n[ \t]*\n$/.test(text)) {
      errors.push(`${file} 文件末尾应只保留一个 LF 换行`);
    }
  }
}

function checkDocs() {
  const docs = execFileSync(
    "git",
    ["ls-files", "--cached", "--others", "--exclude-standard", "-z", "--", "*.md"],
    { encoding: "utf8" },
  )
    .split("\0")
    .filter(file => file && !isVendored(file));

  const links = [
    /\]\(\s*(<[^>\n]+>|(?:\\.|[^()\\\n]|\((?:[^()\n]|\([^()\n]*\))*\))+)\)/g,
    /^ {0,3}\[(?!\^)[^\]\n]+\]:\s*(<[^>\n]+>|\S+)/gm,
    /<(?:a|img)\b[^>]*?\b(?:href|src)\s*=\s*["']([^"']+)["']/gi,
  ];

  for (const file of docs) {
    const text = readFileSync(file, "utf8");
    checkLf(file, text, true);

    const lineCount = text.length === 0 ? 0 : text.replace(/\n$/, "").split("\n").length;
    for (const cap of LINE_CAPS) {
      if (cap.match(file) && lineCount > cap.max) {
        errors.push(`${file} 共 ${lineCount} 行，超过上限 ${cap.max} 行`);
      }
    }

    // 排除注释、围栏代码和行内代码中的链接示例。
    const prose = text
      .replace(/<!--[\s\S]*?-->/g, "")
      .replace(/^ {0,3}(`{3,}|~{3,})[^\n]*\n[\s\S]*?^ {0,3}\1[ \t]*$/gm, "")
      .replace(/(`+)[^\n]*?\1(?!`)/g, "");

    for (const pattern of links) {
      for (const [, raw] of prose.matchAll(pattern)) {
        const dest = raw.trim().replace(/\s+(?:"[^"]*"|'[^']*'|\([^()]*\))$/, "");
        const target = dest.replace(/^<|>$/g, "").replace(/\\([()])/g, "$1").split(/[?#]/)[0];
        if (!target || /^(?:[a-z][a-z\d+.-]*:|\/\/)/i.test(target)) continue;
        try {
          const resolved = decodeURIComponent(target);
          const abs = resolved.startsWith("/") ? "." + resolved : join(dirname(file), resolved);
          if (!existsSync(abs)) {
            errors.push(`${file} 本地链接不存在 ${raw}`);
          }
        } catch {
          errors.push(`${file} 本地链接编码无效 ${raw}`);
        }
      }
    }
  }
  return docs.length;
}

function checkScriptsLf() {
  const files = execFileSync(
    "git",
    ["ls-files", "--cached", "--others", "--exclude-standard", "-z", "--", "scripts/*.mjs", "download.js", "tests/*.cjs"],
    { encoding: "utf8" },
  )
    .split("\0")
    .filter(Boolean);
  for (const file of files) {
    checkLf(file, readFileSync(file, "utf8"), false);
  }
  return files.length;
}

const docCount = checkDocs();
const scriptCount = checkScriptsLf();
if (errors.length) {
  for (const error of errors) console.error(error);
  process.exitCode = 1;
} else {
  console.log(`文档校验通过：${docCount} 份第一方 Markdown 零断链且符合 LF/篇幅规则，${scriptCount} 个脚本无 CR`);
}
