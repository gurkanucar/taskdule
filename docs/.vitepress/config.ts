import fs from 'node:fs'
import path from 'node:path'
import { defineConfig, type DefaultTheme } from 'vitepress'
import { withMermaid } from 'vitepress-plugin-mermaid'
import llmstxt, { copyOrDownloadAsMarkdownButtons } from 'vitepress-plugin-llms'

// Repo layout: every document is `name.md` (English) next to `name.tr.md` (Turkish),
// and every folder's README is its index page. The site maps them to:
//   api/rest/rest-api-design.md     -> /api/rest/rest-api-design
//   api/rest/rest-api-design.tr.md  -> /tr/api/rest/rest-api-design
//   frontend/react/README.md        -> /frontend/react/
const DOCS_DIR = path.resolve(__dirname, '..')
const REPO = 'gurkanucar/taskdule'
// Sidebar groups in reading order.
const SECTIONS = ['getting-started', 'use-cases', 'guide', 'operations', 'faq']

type Lang = 'en' | 'tr'

function langOf(file: string): Lang {
  return file.endsWith('.tr.md') ? 'tr' : 'en'
}

function rewrite(file: string): string {
  const lang = langOf(file)
  let base = lang === 'tr' ? file.slice(0, -'.tr.md'.length) : file.slice(0, -'.md'.length)
  base = base.replace(/(^|\/)README$/, '$1index')
  return `${lang === 'tr' ? 'tr/' : ''}${base}.md`
}

function toLink(file: string): string {
  return '/' + rewrite(file).replace(/(^|\/)index\.md$/, '$1').replace(/\.md$/, '')
}

function titleOf(file: string): string {
  const text = fs.readFileSync(path.join(DOCS_DIR, file), 'utf8')
  return text.match(/^# (.+)$/m)?.[1].trim() ?? path.basename(file)
}

function markdownFiles(dir: string): string[] {
  return fs
    .readdirSync(path.join(DOCS_DIR, dir), { withFileTypes: true })
    .flatMap((entry) => {
      const rel = dir ? `${dir}/${entry.name}` : entry.name
      if (entry.isDirectory()) return entry.name.startsWith('.') ? [] : markdownFiles(rel)
      return entry.name.endsWith('.md') ? [rel] : []
    })
}

// Each folder that holds documents becomes a sidebar group. A folder's README is
// listed first; the remaining documents keep the order of the README's links.
function sidebar(lang: Lang): DefaultTheme.SidebarItem[] {
  const files = markdownFiles('').filter((f) => langOf(f) === lang && f.includes('/'))
  const byDir = new Map<string, string[]>()
  for (const file of files) {
    const dir = path.dirname(file)
    byDir.set(dir, [...(byDir.get(dir) ?? []), file])
  }

  return [...byDir.entries()]
    .sort(([a], [b]) => SECTIONS.indexOf(a) - SECTIONS.indexOf(b))
    .map(([dir, dirFiles]) => {
      const readme = dirFiles.find((f) => /README(\.tr)?\.md$/.test(f))
      const readmeText = readme ? fs.readFileSync(path.join(DOCS_DIR, readme), 'utf8') : ''
      const order = (f: string) => {
        const i = readmeText.indexOf(`(${path.basename(f)})`)
        return i === -1 ? Number.MAX_SAFE_INTEGER : i
      }
      const docs = dirFiles.filter((f) => f !== readme).sort((a, b) => order(a) - order(b) || a.localeCompare(b))
      return {
        text: readme ? titleOf(readme) : dir,
        link: readme ? toLink(readme) : undefined,
        collapsed: false,
        items: docs.map((f) => ({ text: titleOf(f), link: toLink(f) })),
      }
    })
}

function githubSlug(heading: string): string {
  return heading
    .trim()
    .toLowerCase()
    .replace(/[^\p{L}\p{N}\s_-]/gu, '')
    .replace(/\s/g, '-')
}

const rewrites = Object.fromEntries(markdownFiles('').map((f) => [f, rewrite(f)]))

// Documents link to each other by source file name (`x.md`, `x.tr.md`, `README.md`) so
// that they also work when read on GitHub. VitePress would resolve those links against
// the rewritten page URL, so resolve them against the source file here instead.
function resolveSourceLinks(md: any) {
  md.core.ruler.after('inline', 'resolve-source-links', (state: any) => {
    const sourceFile = path.relative(DOCS_DIR, state.env.realPath ?? state.env.path ?? '')
    if (!sourceFile || sourceFile.startsWith('..')) return
    const visit = (tokens: any[]) => {
      for (const token of tokens) {
        if (token.children) visit(token.children)
        if (token.type !== 'link_open') continue
        const href: string = token.attrGet('href') ?? ''
        const match = href.match(/^([^:#?]+\.md)(#.*)?$/)
        if (!match) continue
        const target = path.posix.normalize(path.posix.join(path.posix.dirname(sourceFile), match[1]))
        if (target.startsWith('..') || !rewrites[target]) continue
        token.attrSet('href', toLink(target) + (match[2] ?? ''))
      }
    }
    visit(state.tokens)
  })
}

// Mermaid diagrams render on the site the same way GitHub renders them.
export default withMermaid(defineConfig({
  title: 'Taskdule',
  base: '/taskdule/',
  cleanUrls: true,
  lastUpdated: true,
  rewrites,
  srcExclude: ['**/.gitkeep'],
  vite: {
    // Generates /llms.txt (index), /llms-full.txt (every English document in one file) and a .md
    // copy of each page. Turkish pages keep their own .md copy but are left out of the two
    // combined files, so an LLM does not get every document twice.
    plugins: [
      llmstxt({
        domain: 'https://gurkanucar.github.io',
        sidebar: sidebar('en'),
        ignoreFilesPerOutput: { llmsTxt: ['tr/**', '**/*.tr.md'], llmsFullTxt: ['tr/**', '**/*.tr.md'] },
      }),
    ],
  },
  markdown: {
    config: (md) => {
      md.use(resolveSourceLinks)
      // "Copy page" / "Download as Markdown" buttons at the top of every page, for pasting into an LLM.
      md.use(copyOrDownloadAsMarkdownButtons)
      // Inline code is not compiled as a Vue template, so examples such as the
      // ICU plural `{count, plural, other{{count} items}}` render as written.
      const renderInlineCode = md.renderer.rules.code_inline!
      md.renderer.rules.code_inline = (...args) => renderInlineCode(...args).replace(/^<code/, '<code v-pre')
    },
    // Same heading ids as GitHub, so `#anchor` links work in both places
    // (keeps Turkish letters: `#material_ui-geçişi`, not `#material_ui-gecisi`).
    anchor: { slugify: githubSlug },
  },
  themeConfig: {
    search: { provider: 'local' },
    socialLinks: [{ icon: 'github', link: `https://github.com/${REPO}` }],
    outline: { level: [2, 3] },
  },
  locales: {
    root: {
      label: 'English',
      lang: 'en-US',
      description: 'Durable, database-backed background jobs for Java and Spring Boot.',
      themeConfig: {
        sidebar: sidebar('en'),
        editLink: {
          pattern: ({ filePath }) => `https://github.com/gurkanucar/taskdule/edit/master/docs/${filePath}`,
          text: 'Edit this page on GitHub',
        },
      },
    },
    tr: {
      label: 'Türkçe',
      lang: 'tr-TR',
      link: '/tr/',
      description: 'Java ve Spring Boot için kalıcı, veritabanı tabanlı background job kütüphanesi.',
      themeConfig: {
        sidebar: sidebar('tr'),
        editLink: {
          pattern: ({ filePath }) => `https://github.com/gurkanucar/taskdule/edit/master/docs/${filePath}`,
          text: "Bu sayfayı GitHub'da düzenle",
        },
        outline: { label: 'Bu sayfada', level: [2, 3] },
        llms: {
          copyText: 'Sayfayı kopyala',
          copiedText: 'Kopyalandı',
          viewMarkdownText: 'Markdown olarak görüntüle',
          openInAIText: '{provider} ile aç',
        },
        docFooter: { prev: 'Önceki', next: 'Sonraki' },
        lastUpdated: { text: 'Son güncelleme' },
        returnToTopLabel: 'Başa dön',
        sidebarMenuLabel: 'Menü',
        darkModeSwitchLabel: 'Tema',
      },
    },
  },
}))
