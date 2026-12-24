import fs from 'node:fs'
import path from 'node:path'
import assert from 'node:assert/strict'
import { babelParse } from '@vue/compiler-sfc'

const root = path.resolve(import.meta.dirname, '../..')
const read = (file) => fs.readFileSync(path.join(root, file), 'utf8')
const spec = JSON.parse(read('docs/contracts/care-v1.json'))
const backend = 'backend/src/main/java/com/example/elderly/care/'
const java = (name) => read(backend + name + '.java')
const actual = new Map()
for (const file of fs.readdirSync(path.join(root, backend)).filter((f) => f.endsWith('.java'))) {
  const source = read(backend + file)
  const prefix = source.match(/@RequestMapping\("([^"]+)"\)/)?.[1]
  if (!prefix) continue
  for (const match of source.matchAll(
    /@(Get|Post|Put|Delete|Patch)Mapping\(([^)]+)\)\s*(?:@Transactional\s*)?public\s+([^{]+)\{/g,
  )) {
    const request = match[3].match(/@RequestBody(?:\([^)]+\))?\s+([\w.]+)/)?.[1]
    for (const [, url] of match[2].matchAll(/"([^"]+)"/g)) {
      const key = match[1].toUpperCase() + ' ' + prefix + url
      assert(!actual.has(key), 'Duplicate route ' + key)
      actual.set(key, request?.split('.').pop())
    }
  }
}
const expected = new Map()
for (const entry of spec.endpoints) {
  const [method, url, body] = entry.split(' ')
  const key = method + ' ' + spec.prefix + url
  assert(!expected.has(key), 'Duplicate declared route ' + key)
  if (body) assert(spec.requestTypes[body], 'Unknown request ' + body)
  expected.set(key, body?.split('.').pop())
}
assert.deepEqual(actual, expected)

const types = new Map(),
  dictionaries = new Map()
for (const file of ['api', 'requests', 'visit', 'alarm', 'risk']) {
  const source = read('frontend/src/views/care/' + file + '.ts')
  const tree = babelParse(source, { sourceType: 'module', plugins: ['typescript'] })
  for (const stmt of tree.program.body) {
    const decl = stmt.declaration
    if (!decl) continue
    const members =
      decl.type === 'TSInterfaceDeclaration' ? decl.body.body : decl.typeAnnotation?.members
    if (Array.isArray(members))
      types.set(
        decl.id.name,
        Object.fromEntries(
          members.map((member) => {
            const value = member.typeAnnotation.typeAnnotation
            return [member.key.name, source.slice(value.start, value.end).replaceAll(/\s+/g, '')]
          }),
        ),
      )
    for (const item of decl.declarations || [])
      if (item.init?.type === 'ObjectExpression') {
        dictionaries.set(
          item.id.name,
          Object.fromEntries(item.init.properties.map((p) => [p.key.name, p.value.value])),
        )
      }
  }
}
const wire = {
  long: 'number',
  Long: 'number',
  Integer: 'number',
  int: 'number',
  Double: 'number',
  UUID: 'string',
  boolean: 'boolean',
  Boolean: 'boolean',
  String: 'string',
  LocalDate: 'string',
  LocalDateTime: 'string',
  'List<Plan>': 'VisitPlan[]',
  'Set<String>': 'string[]',
  'List<Map<String,Object>>': 'Record<string, unknown>[]',
  'List<String>': 'string[]',
  'List<String>': 'string[]',
  'Map<String,String>': 'Record<string,string>',
}
wire['List<Plan>'] = 'VisitPlan[]'
for (const [record, ts] of Object.entries({ ...spec.requestTypes, ...spec.responses })) {
  const [owner, name] = record.split('.')
  const fields = java(owner).match(new RegExp('record\\s+' + name + '\\s*\\(([^)]+)\\)'))?.[1]
  const frontend = types.get(ts)
  assert(fields && frontend, record + ' / ' + ts + ' missing')
  const pairs = fields.split(/,(?![^<>]*>)/).map((f) => f.trim().split(/\s+/))
  assert.deepEqual(pairs.map((p) => p[1]).sort(), Object.keys(frontend).sort(), record + ' fields')
  for (const [type, key] of pairs) {
    const target = key === 'alertId' ? 'string' : wire[type]
    const actualType = frontend[key].replace('|null', '')
    assert(
      target === actualType || (target === 'string' && /^'[^']+'(\|'[^']+')*$/.test(actualType)),
      record + '.' + key + ' ' + actualType + ' vs ' + target,
    )
  }
}
for (const [symbol, ts] of Object.entries(spec.dictionaries)) {
  const [owner, name] = symbol.split('.')
  const body = java(owner).match(new RegExp('\\b' + name + '\\s*=\\s*(Map|Set)\\.of\\(([^)]+)\\)'))
  const values = [...body[2].matchAll(/"([^"]+)"/g)].map((m) => m[1])
  const labels = dictionaries.get(ts)
  if (body[1] === 'Set') assert.deepEqual(values.sort(), Object.keys(labels).sort(), symbol)
  else
    assert.deepEqual(
      Object.fromEntries(values.flatMap((key, i) => (i % 2 ? [] : [[key, values[i + 1]]]))),
      labels,
      symbol,
    )
}
console.log(
  'Care contract check passed:',
  actual.size,
  'routes, Java records, TypeScript fields and status dictionaries',
)
