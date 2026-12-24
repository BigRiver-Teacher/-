import type { ContractSchema, CriticalContractName } from './criticalContracts'
import { getCriticalContract } from './criticalContracts'

export interface ContractIssue {
  path: string
  message: string
}

function isObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function validate(value: unknown, schema: ContractSchema, path: string, issues: ContractIssue[]): void {
  if (value === null || value === undefined) {
    if (schema.required && !schema.nullable) issues.push({ path, message: 'required value is missing' })
    return
  }
  if (schema.validate && !schema.validate(value)) {
    issues.push({ path, message: 'custom validation failed' })
    return
  }
  if (schema.kind === 'object') {
    if (!isObject(value)) {
      issues.push({ path, message: 'expected object' })
      return
    }
    for (const [field, child] of Object.entries(schema.fields ?? {})) {
      validate(value[field], child, `${path}.${field}`, issues)
    }
    return
  }
  if (schema.kind === 'array') {
    if (!Array.isArray(value)) {
      issues.push({ path, message: 'expected array' })
      return
    }
    value.forEach((item, index) => validate(item, schema.item!, `${path}[${index}]`, issues))
    return
  }
  if (typeof value !== schema.kind) issues.push({ path, message: `expected ${schema.kind}` })
}

export function collectContractIssues(schema: ContractSchema, value: unknown): ContractIssue[] {
  const issues: ContractIssue[] = []
  validate(value, schema, '$', issues)
  return issues
}

export function assertContractResponse(name: CriticalContractName, value: unknown): void {
  const issues = collectContractIssues(getCriticalContract(name).response, value)
  if (issues.length) {
    throw new Error(`${name} response contract failed\n${issues.map((issue) => `${issue.path}: ${issue.message}`).join('\n')}`)
  }
}

export function assertContractRequest(name: CriticalContractName, value: unknown): void {
  const request = getCriticalContract(name).request
  if (!request) return
  const issues = collectContractIssues(request, value)
  if (issues.length) {
    throw new Error(`${name} request contract failed\n${issues.map((issue) => `${issue.path}: ${issue.message}`).join('\n')}`)
  }
}

export function assertContractStatus(name: CriticalContractName, status: number): void {
  const contract = getCriticalContract(name)
  if (status !== contract.successStatus && !contract.errorStatuses.includes(status)) {
    throw new Error(`${name} returned undocumented HTTP status ${status}`)
  }
}
