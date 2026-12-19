import './care-contract-check.mjs'
import fs from 'node:fs'
import path from 'node:path'

const root = path.resolve(import.meta.dirname, '../..')
const contractPath = path.join(root, 'docs/contracts/phase3-api-contracts.json')
const contract = JSON.parse(fs.readFileSync(contractPath, 'utf8'))
const fixturePath = path.join(root, 'docs/contracts/phase3-fixtures.json')
const fixtures = JSON.parse(fs.readFileSync(fixturePath, 'utf8'))
const failures = []

function assert(condition, message) {
  if (!condition) failures.push(message)
}

function checkResponseSample() {
  const sample = { code: 200, message: 'ok', data: null, timestamp: '2026-12-19 12:34:56' }
  for (const key of contract.response.keys) assert(Object.hasOwn(sample, key), `response missing ${key}`)
  assert(sample.code === contract.response.successCode, 'success code must be 200')
  assert(new RegExp(contract.response.timestampPattern).test(sample.timestamp), 'timestamp format mismatch')
  for (const code of contract.response.errorCodes) {
    const error = { ...sample, code, data: null }
    assert(error.code === code && error.data === null, `error response ${code} must have null data`)
  }
}

function checkEndpoints() {
  const seen = new Set()
  for (const endpoint of contract.endpoints) {
    const key = `${endpoint.method} ${endpoint.path}`
    assert(!seen.has(key), `duplicate endpoint ${key}`)
    seen.add(key)
    assert(/^(GET|POST|PUT|DELETE|PATCH)$/.test(endpoint.method), `${endpoint.id}: invalid HTTP method`)
    assert(endpoint.path.startsWith('/api/'), `${endpoint.id}: path must use /api prefix`)
    assert(endpoint.successStatus === 200, `${endpoint.id}: success status must be 200`)
    for (const status of endpoint.errorStatuses || []) {
      assert(contract.response.errorCodes.includes(status), `${endpoint.id}: undeclared error status ${status}`)
    }
    if (endpoint.requiredRequest) {
      assert(endpoint.requiredRequest.length > 0, `${endpoint.id}: requiredRequest cannot be empty`)
      assert(new Set(endpoint.requiredRequest).size === endpoint.requiredRequest.length, `${endpoint.id}: duplicate required request field`)
    }
    if (endpoint.oneOfRequest) assert(endpoint.oneOfRequest.length > 1, `${endpoint.id}: oneOfRequest needs alternatives`)
  }
}

function checkPagination() {
  assert(contract.pagination.required.join(',') === 'total,list', 'pagination must require total and list')
  assert(contract.pagination.totalType === 'integer', 'pagination total must be integer')
  assert(contract.pagination.listType === 'array', 'pagination list must be array')
}

function checkFixtures() {
  const endpointIds = new Set(contract.endpoints.map((endpoint) => endpoint.id))
  for (const fixture of fixtures.fixtures || []) {
    assert(endpointIds.has(fixture.id), `fixture ${fixture.id} is not in endpoint inventory`)
    for (const sample of [fixture.success, ...(fixture.errors || [])]) {
      assert(Number.isInteger(sample.httpStatus), `${fixture.id}: fixture HTTP status must be integer`)
      const body = sample.body
      for (const key of contract.response.keys) assert(Object.hasOwn(body, key), `${fixture.id}: fixture missing ${key}`)
      assert(body.code === sample.httpStatus, `${fixture.id}: HTTP and body code differ`)
      if (sample.httpStatus === 200) assert(body.data !== null, `${fixture.id}: success fixture data cannot be null`)
      else assert(body.data === null, `${fixture.id}: error fixture data must be null`)
      assert(new RegExp(contract.response.timestampPattern).test(body.timestamp), `${fixture.id}: fixture timestamp format mismatch`)
    }
  }
}

checkResponseSample()
checkEndpoints()
checkPagination()
checkFixtures()

if (failures.length) {
  console.error(`Contract check failed with ${failures.length} issue(s)`)
  for (const failure of failures) console.error(`- ${failure}`)
  process.exitCode = 1
} else {
  console.log(`Contract check passed: ${contract.endpoints.length} endpoints, unified response and pagination rules`)
}
