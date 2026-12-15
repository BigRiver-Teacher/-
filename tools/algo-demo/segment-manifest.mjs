import { basename } from 'node:path'

/** FFmpeg lists completed segments. A trailing partial CSV record is ignored. */
export function parseSegmentManifest(text) {
  const entries = []
  for (const line of text.split(/\r?\n/).slice(0, -1)) {
    const match = line.match(/^(?:"((?:[^"]|"")*)"|([^,]+)),([\d.eE+-]+),([\d.eE+-]+)$/)
    if (!match) continue
    const name = basename((match[1] ?? match[2]).replaceAll('""', '"'))
    const startMs = Number(match[3]) * 1000
    const endMs = Number(match[4]) * 1000
    if (!/^seg_\d+\.mp4$/.test(name) || !Number.isFinite(startMs) || !Number.isFinite(endMs) || startMs < 0 || endMs <= startMs) continue
    entries.push({ name, startMs, endMs })
  }
  return entries
}
