// 產生 docs/images 的架構圖、ER 圖與 docs/er-model.md。
// 資料表定義取自 docs/architecture.html，已由 Flyway 建立的資料表以綠色標示。
//
// 使用方式（需要已安裝的 Edge 或 Chrome）：
//   cd docs/diagrams && npm install && npm run build
import { readFileSync, readdirSync, writeFileSync } from 'node:fs'
import ELK from 'elkjs/lib/elk.bundled.js'
import { chromium } from 'playwright-core'

const docs = new URL('../', import.meta.url)
const read = (path) => readFileSync(new URL(path, docs), 'utf8').replace(/\r\n/g, '\n')

// ---- 資料表定義 ----

const html = read('architecture.html')
const start = html.indexOf('const db=[') + 'const db='.length
const groups = new Function(`return ${html.slice(start, html.indexOf(']]]];', start) + 4)}`)()
const migrations = '../backend/src/main/resources/db/migration/'
const built = new Set(
  readdirSync(new URL(migrations, docs)).flatMap((f) => [...read(migrations + f).matchAll(/CREATE TABLE (\w+)/g)].map((m) => m[1])),
)
const tables = new Map(groups.flatMap(([, list]) => list.map((t) => [t[0], parse(t)])))
for (const t of tables.values()) {
  for (const c of t.columns) if (c.target && !tables.has(c.target)) throw new Error(`${t.name}.${c.name} 參照不存在的 ${c.target}`)
}

function parse([name, label, text]) {
  const columns = text.split('\n').flatMap((line) => {
    const [names, types, note] = line.split('|')
    const typeList = types.split(' / ')
    return names.split(' / ').map((column, i) => ({
      name: column,
      type: typeList[i] ?? typeList[0],
      target: note.includes('FK') ? (/FK → (\w+)/.exec(note)?.[1] ?? column.replace(/_id$/, '')) : null,
      primary: note.startsWith('主鍵'),
      unique: note.startsWith('主鍵') || (/唯一/.test(note) && !/組合唯一|內唯一|唯一識別碼/.test(note)),
    }))
  })
  if (!columns.some((c) => c.primary) && !text.includes('兩者組合唯一')) {
    columns.unshift({ name: 'id', type: 'bigint', target: null, primary: true, unique: true })
  }
  return { name, label: label.replace(/[；，（].*$/, ''), columns }
}

// ---- 繪圖 ----

const FONT = '"Microsoft JhengHei","Noto Sans TC","PingFang TC",sans-serif'
const LINE = '#5f6b7a'
const esc = (s) => String(s).replace(/[&<>"]/g, (c) => `&#${c.charCodeAt(0)};`)
const width = (s, size = 13) => [...s].reduce((w, c) => w + (c.charCodeAt(0) > 255 ? size : size * 0.58), 0)
const text = (x, y, s, o = {}) =>
  `<text x="${x}" y="${y}" font-size="${o.size ?? 13}" fill="${o.fill ?? '#1f2933'}" font-weight="${o.weight ?? 400}" text-anchor="${o.anchor ?? 'start'}">${esc(s)}</text>`
const svg = (w, h, body) =>
  `<svg xmlns="http://www.w3.org/2000/svg" width="${w}" height="${h}" viewBox="0 0 ${w} ${h}" font-family='${FONT}'><rect width="${w}" height="${h}" fill="#fff"/>${body}</svg>`

const HEAD = 44
const ROW = 22

/** 資料表方塊；columns 為 false 時只畫名稱。 */
function tableNode(name, columns) {
  const t = tables.get(name)
  const rows = columns ? t.columns : []
  const nameWidth = Math.max(0, ...rows.map((c) => width(c.name)))
  const typeWidth = Math.max(0, ...rows.map((c) => width(c.type, 12)))
  const refWidth = Math.max(0, ...rows.map((c) => (c.target ? width(`→ ${c.target}`, 12) : 0)))
  const w = Math.ceil(Math.max(width(t.name, 14) * 1.08 + 28, width(t.label, 12) + 28, rows.length ? nameWidth + typeWidth + refWidth + 78 : 0))
  const h = HEAD + (rows.length ? rows.length * ROW + 6 : 0)
  const draw = (x, y) => {
    const [head, border] = built.has(name) ? ['#c8e6c9', '#2e7d32'] : ['#dbe7f5', '#1565c0']
    let s = `<rect x="${x}" y="${y}" width="${w}" height="${h}" rx="4" fill="#fff" stroke="${border}"/>`
    s += `<path d="M${x} ${y + HEAD}V${y + 4}q0-4 4-4h${w - 8}q4 0 4 4V${y + HEAD}z" fill="${head}" stroke="${border}"/>`
    s += text(x + 12, y + 19, t.name, { size: 14, weight: 700 }) + text(x + 12, y + 36, t.label, { size: 12, fill: '#3e4c59' })
    rows.forEach((c, i) => {
      const base = y + HEAD + i * ROW + 18
      const key = c.primary ? 'PK' : c.target ? 'FK' : c.unique ? 'UK' : ''
      s += text(x + 10, base, key, { size: 10, weight: 700, fill: key === 'PK' ? '#b45309' : '#64748b' })
      s += text(x + 32, base, c.name, { weight: c.primary ? 700 : 400 })
      s += text(x + 32 + nameWidth + 16, base, c.type, { size: 12, fill: '#7b8794' })
      if (c.target) s += text(x + w - 10, base, `→ ${c.target}`, { size: 12, fill: '#1565c0', anchor: 'end' })
    })
    return s
  }
  const rowY = (column) => HEAD + rows.findIndex((c) => c.name === column) * ROW + 13
  return { id: name, width: w, height: h, draw, rowY }
}

/** 由左到右、只走水平與垂直線的關聯圖。edges：[上層, 下層, { column, one, label }] */
async function erDiagram(names, edges, columns) {
  const nodes = names.map((n) => tableNode(n, columns))
  const byName = new Map(nodes.map((n) => [n.id, n]))
  // 同一張表同時有「一筆」與「多筆」的連線時，起點分開，避免符號重疊
  const mixed = (name) => new Set(edges.filter(([p]) => p === name).map(([, , o]) => !!o.many)).size > 1
  const layout = await new ELK().layout({
    id: 'root',
    layoutOptions: {
      'elk.algorithm': 'layered',
      'elk.direction': 'RIGHT',
      'elk.edgeRouting': 'ORTHOGONAL',
      'elk.layered.spacing.nodeNodeBetweenLayers': columns ? '64' : '96',
      'elk.spacing.nodeNode': '28',
      'elk.spacing.edgeNode': '18',
      'elk.layered.spacing.edgeNodeBetweenLayers': '22',
      'elk.layered.nodePlacement.strategy': 'NETWORK_SIMPLEX',
      'elk.layered.considerModelOrder.strategy': 'NODES_AND_EDGES',
      'elk.aspectRatio': '1.5',
      'elk.spacing.componentComponent': '36',
      'elk.padding': '[top=20,left=20,bottom=20,right=20]',
    },
    children: nodes.map((n) => ({
      id: n.id,
      width: n.width,
      height: n.height,
      layoutOptions: { 'elk.portConstraints': 'FIXED_POS' },
      ports: [
        { id: `${n.id}:out`, x: n.width, y: HEAD / 2, width: 0, height: 0, layoutOptions: { 'elk.port.side': 'EAST' } },
        { id: `${n.id}:many`, x: n.width, y: HEAD / 2 + (mixed(n.id) ? 14 : 0), width: 0, height: 0, layoutOptions: { 'elk.port.side': 'EAST' } },
        ...edges
          .filter(([, child]) => child === n.id)
          .map(([parent, , o], i, all) => ({
            id: `${n.id}:${parent}:${o.column}`,
            x: 0,
            y: columns ? n.rowY(o.column) : (HEAD * (i + 1)) / (all.length + 1),
            width: 0,
            height: 0,
            layoutOptions: { 'elk.port.side': 'WEST' },
          })),
      ],
    })),
    edges: edges.map(([parent, child, o], i) => ({
      id: `e${i}`,
      sources: [`${parent}:${o.many ? 'many' : 'out'}`],
      targets: [`${child}:${parent}:${o.column}`],
    })),
  })
  let body = ''
  layout.edges.forEach((e, i) => {
    const s = e.sections[0]
    const points = [s.startPoint, ...(s.bendPoints ?? []), s.endPoint]
    const { x: ex, y: ey } = s.endPoint
    const { x: sx, y: sy } = s.startPoint
    const { one, label, many } = edges[i][2]
    body += `<path d="M${points.map((p) => `${p.x} ${p.y}`).join('L')}" fill="none" stroke="${LINE}" stroke-width="1.4" stroke-linejoin="round"/>`
    // 直線代表一筆，分岔代表多筆
    body += `<path d="${many ? `M${sx + 10} ${sy}L${sx} ${sy - 6}M${sx + 10} ${sy}L${sx} ${sy + 6}` : `M${sx + 7} ${sy - 5}v10`}${one ? `M${ex - 7} ${ey - 5}v10` : `M${ex - 10} ${ey}L${ex} ${ey - 6}M${ex - 10} ${ey}L${ex} ${ey + 6}`}" fill="none" stroke="${LINE}" stroke-width="1.4"/>`
    if (label) {
      const w = width(label, 12) + 8
      body += `<rect x="${ex - 14 - w}" y="${ey - 9}" width="${w}" height="18" fill="#fff"/>` + text(ex - 18, ey + 4, label, { size: 12, fill: '#3e4c59', anchor: 'end' })
    }
  })
  for (const n of layout.children) body += byName.get(n.id).draw(n.x, n.y)
  return svg(Math.ceil(layout.width), Math.ceil(layout.height), body)
}

/** 同一張圖內的外鍵；同一對資料表只畫一條，其餘由欄位旁的「→」表示。 */
function relationsWithin(names) {
  const seen = new Set()
  return names.flatMap((child) =>
    tables.get(child).columns.flatMap((c) => {
      const pair = `${c.target}>${child}`
      if (!c.target || c.target === child || !names.includes(c.target) || seen.has(pair)) return []
      seen.add(pair)
      return [[c.target, child, { column: c.name, one: c.unique }]]
    }),
  )
}

function box(x, y, w, h, lines, o = {}) {
  const top = y + h / 2 - (lines.length - 1) * 10 + 5
  return (
    `<rect x="${x}" y="${y}" width="${w}" height="${h}" rx="6" fill="${o.fill ?? '#fff'}" stroke="${o.stroke ?? '#1565c0'}"${o.dashed ? ' stroke-dasharray="5 4"' : ''}/>` +
    lines.map((l, i) => text(x + w / 2, top + i * 20, l, { anchor: 'middle', size: i ? 12 : 15, weight: i ? 400 : 700, fill: i ? '#3e4c59' : '#1f2933' })).join('')
  )
}

function arrow(points, o = {}) {
  const [last, before] = [points.at(-1), points.at(-2)]
  const head = ([x, y], [px, py]) => {
    const dx = Math.sign(x - px)
    const dy = Math.sign(y - py)
    return `<path d="M${x} ${y}L${x - 9 * dx - 5 * dy} ${y - 9 * dy - 5 * dx}L${x - 9 * dx + 5 * dy} ${y - 9 * dy + 5 * dx}z" fill="${LINE}"/>`
  }
  return (
    `<path d="M${points.map((p) => p.join(' ')).join('L')}" fill="none" stroke="${LINE}" stroke-width="1.6"${o.dashed ? ' stroke-dasharray="5 4"' : ''}/>` +
    head(last, before) + (o.both ? head(points[0], points[1]) : '') +
    (o.label ? text(o.at[0], o.at[1], o.label, { size: 12, anchor: 'middle', fill: '#3e4c59' }) : '')
  )
}

const GREEN = { fill: '#e8f5e9', stroke: '#2e7d32' }
const PLANNED = { fill: '#fff', stroke: '#7b8794', dashed: true }

function architecture() {
  const legend =
    `<rect x="20" y="384" width="22" height="14" rx="3" fill="${GREEN.fill}" stroke="${GREEN.stroke}"/>` + text(50, 396, '已完成') +
    `<rect x="116" y="384" width="22" height="14" rx="3" fill="#fff" stroke="${PLANNED.stroke}" stroke-dasharray="4 3"/>` + text(146, 396, '規劃中')
  return svg(980, 420,
    '<rect x="410" y="20" width="250" height="340" rx="8" fill="#f5f7fa" stroke="#9aa5b1"/>' + text(535, 46, 'Spring Boot 後端', { anchor: 'middle', size: 14, weight: 700 }) +
    box(20, 64, 120, 70, ['瀏覽器', 'Vue 3 + Quasar'], GREEN) + box(220, 64, 130, 70, ['Nginx', '靜態檔案與轉送'], GREEN) +
    box(435, 64, 200, 70, ['登入與權限檢查', 'JWT Cookie、CSRF'], GREEN) + box(435, 170, 200, 70, ['功能模組', '依功能分開，共用交易'], GREEN) +
    box(435, 276, 200, 70, ['背景工作', '外部呼叫、逾期提醒'], PLANNED) +
    box(770, 170, 190, 70, ['PostgreSQL', '業務資料與稽核紀錄'], GREEN) + box(770, 64, 190, 70, ['檔案儲存位置', '圖面、規格書'], GREEN) +
    box(770, 276, 190, 70, ['外部程式', '例如 ERP'], GREEN) +
    arrow([[140, 99], [220, 99]]) + arrow([[350, 99], [435, 99]], { label: '/api', at: [382, 91] }) + arrow([[535, 134], [535, 170]]) +
    arrow([[635, 212], [770, 212]], { label: 'MyBatis', at: [715, 205] }) +
    arrow([[635, 190], [690, 190], [690, 99], [770, 99]]) +
    arrow([[635, 311], [770, 311]], { dashed: true, both: true, label: '簽章呼叫、回呼', at: [715, 303] }) + legend)
}

function modules() {
  const layers = [
    ['變更單據', ['Item Change', 'BOM Apply', 'Document Change', 'ECR', 'ECN']],
    ['共用流程', ['單據架構', '簽核引擎', '發行檢查']],
    ['工程資料', ['產品與專案', '零件', 'BOM', '文件與圖面', '供應商', 'Excel 匯入匯出']],
    ['共用基礎', ['登入與權限', '稽核紀錄', '出庫入庫與版次', '全域搜尋', '通知', '儀表板']],
  ]
  const done = new Set(['登入與權限', '稽核紀錄', '產品與專案', '零件', 'BOM', '出庫入庫與版次', '全域搜尋', '通知', '儀表板', 'Excel 匯入匯出', '文件與圖面', '供應商', '單據架構', '簽核引擎', '發行檢查', 'Item Change', 'BOM Apply', 'Document Change', 'ECR', 'ECN'])
  let s = ''
  layers.forEach(([name, items], i) => {
    const y = 20 + i * 104
    s += `<rect x="20" y="${y}" width="920" height="76" rx="8" fill="#f5f7fa" stroke="#9aa5b1"/>` + text(36, y + 43, name, { size: 15, weight: 700 })
    const w = (790 - (items.length - 1) * 12) / items.length
    items.forEach((m, j) => (s += box(134 + j * (w + 12), y + 14, w, 48, [m], done.has(m) ? GREEN : PLANNED)))
    if (i < layers.length - 1) s += arrow([[480, y + 76], [480, y + 104]])
  })
  return svg(960, 432, s)
}

// ---- 輸出 ----

const images = { architecture: architecture(), modules: modules() }
images['er-engineering'] = await erDiagram(
  'project product part part_revision bom document bom_revision document_revision bom_line bom_substitute'.split(' '),
  [
    ['product', 'project', { column: 'a', many: true, label: '多對多' }],
    ['product', 'part', { column: 'a', many: true, label: '專用零件' }],
    ['part', 'part_revision', { column: 'a', label: '版次' }],
    ['part', 'bom', { column: 'a', one: true, label: '一份' }],
    ['part', 'document', { column: 'a', many: true, label: '多對多' }],
    ['bom', 'bom_revision', { column: 'a', label: '版次' }],
    ['document', 'document_revision', { column: 'a', label: '版次' }],
    ['bom_revision', 'bom_line', { column: 'a', label: '明細' }],
    ['bom_line', 'bom_substitute', { column: 'a', label: '替代料' }],
  ],
  false,
)
images['er-forms'] = await erDiagram(
  'form_type form ecr release_form approval_instance form_item approval_step approval_task'.split(' '),
  [
    ['form_type', 'form', { column: 'a', label: '類型' }],
    ['form', 'ecr', { column: 'a', one: true, label: '專屬資料' }],
    ['form', 'release_form', { column: 'a', one: true, label: '專屬資料' }],
    ['form', 'approval_instance', { column: 'a', label: '每次送簽' }],
    ['release_form', 'form_item', { column: 'a', label: '影響項目' }],
    ['approval_instance', 'approval_step', { column: 'a', label: '關卡' }],
    ['approval_step', 'approval_task', { column: 'a', label: '待簽' }],
  ],
  false,
)

/** 較大的群組拆成多張圖。 */
const SPLIT = {
  '零件與 BOM': [
    ['零件', 'part_category uom part part_revision duplicate_waiver custom_attribute custom_attribute_category'],
    ['BOM', 'bom bom_revision bom_line bom_substitute adoption_confirm'],
  ],
  單據設定與共用單據: [
    ['單據設定', 'form_type form_type_version form_field form_state form_transition form_action'],
    ['共用單據與外部呼叫', 'form form_attachment webhook_endpoint webhook_delivery'],
  ],
  簽核: [
    ['流程設定', 'approval_template approval_template_step approval_step_assignee approval_delegation'],
    ['送簽後的紀錄', 'approval_instance approval_step approval_task program_call'],
  ],
}

const done = [...tables.keys()].filter((t) => built.has(t)).length
const anchor = (title) => title.replaceAll(' ', '-').toLowerCase()
const out = [
  '# DB ER Model', '',
  '<!-- 此檔案由 docs/diagrams/build.mjs 產生，請勿直接修改 -->', '',
  `共 ${tables.size} 張資料表，依功能分為 ${groups.length} 組，目前已建立 ${done} 張。欄位用途見 [\`architecture.html\`](architecture.html) 的「DB 設計」。`, '',
  '- 綠色是已建立的資料表，藍色是規劃中的資料表。點選圖片可以放大。',
  '- 連線由上層資料表連到下層的外鍵欄位；右端分岔表示多筆，直線表示最多一筆。',
  '- 欄位右側的「→」是外鍵參照的資料表。參照其他圖的資料表時只標示名稱，不畫線。',
  '- 可編輯的資料表另有建立與修改的時間、人員，以及防止互相覆蓋的 `version`，圖中省略。', '',
  '## 目錄', '',
  ...groups.map(([title, list]) => `- [${title}](#${anchor(title)})（${list.length} 張）`),
]
for (const [index, [title, list]] of groups.entries()) {
  const parts = SPLIT[title]?.map(([name, names]) => [name, names.split(' ')]) ?? [[title, list.map(([name]) => name)]]
  if (parts.flatMap(([, n]) => n).length !== list.length) throw new Error(`${title} 拆圖後的資料表數量不符`)
  out.push('', `## ${title}`)
  for (const [i, [name, names]] of parts.entries()) {
    const file = `er-${index + 1}${parts.length > 1 ? 'abc'[i] : ''}`
    images[file] = await erDiagram(names, relationsWithin(names), true)
    if (parts.length > 1) out.push('', `### ${title}：${name}`)
    out.push('', `[![${name} ER 圖](images/${file}.png)](images/${file}.png)`)
  }
  out.push('', '| 資料表 | 說明 | 狀態 |', '| --- | --- | --- |')
  for (const [name, label] of list) out.push(`| \`${name}\` | ${label} | ${built.has(name) ? '已建立' : '規劃中'} |`)
}
writeFileSync(new URL('er-model.md', docs), out.join('\n') + '\n')

const browser = await chromium.launch({ channel: process.env.BROWSER ?? 'msedge' })
const page = await (await browser.newContext({ deviceScaleFactor: 2 })).newPage()
for (const [name, content] of Object.entries(images)) {
  await page.setContent(`<body style="margin:0">${content}</body>`)
  const element = page.locator('svg')
  const { width: w, height: h } = await element.boundingBox()
  await page.setViewportSize({ width: Math.ceil(w), height: Math.ceil(h) })
  await element.screenshot({ path: decodeURIComponent(new URL(`images/${name}.png`, docs).pathname).replace(/^\/([A-Za-z]:)/, '$1') })
  console.log(`${name}.png ${w}x${h}`)
}
await browser.close()
console.log(`er-model.md：${tables.size} 張資料表，已建立 ${done} 張`)
