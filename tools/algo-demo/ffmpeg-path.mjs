import { existsSync, readdirSync } from 'node:fs'
import { homedir } from 'node:os'
import { posix, win32 } from 'node:path'
import { fileURLToPath } from 'node:url'

/** Resolve only existing binaries; project paths never depend on the launch cwd. */
export function resolveFfmpeg({
  env = process.env,
  platform = process.platform,
  projectRoot = fileURLToPath(new URL('../../', import.meta.url)),
  userDirectory = homedir(),
  exists = existsSync,
  readDirectory = readdirSync,
} = {}) {
  const paths = platform === 'win32' ? win32 : posix
  const executable = platform === 'win32' ? 'ffmpeg.exe' : 'ffmpeg'
  const pathEntries = (env.PATH || env.Path || '').split(paths.delimiter).filter(Boolean)
  const findOnPath = (name) => pathEntries.map((dir) => paths.join(dir.replace(/^"|"$/g, ''), name)).find(exists)
  const explicit = (env.FFMPEG_BIN || '').trim().replace(/^"|"$/g, '')
  if (explicit) {
    if (paths.isAbsolute(explicit) || /[\\/]/.test(explicit)) return exists(explicit) ? explicit : null
    return findOnPath(explicit) || null
  }

  const bundled = paths.join(projectRoot, 'tools', 'algo-demo', 'bin', executable)
  if (exists(bundled)) return bundled
  const onPath = findOnPath(executable)
  if (onPath) return onPath

  const envRoots = [env.VIRTUAL_ENV, env.CONDA_PREFIX,
    paths.join(projectRoot, 'algorithm', '.venv'), paths.join(projectRoot, '.venv')].filter(Boolean)
  if (platform === 'win32') {
    const known = ['C:\\ffmpeg\\bin\\ffmpeg.exe', 'C:\\Program Files\\ffmpeg\\bin\\ffmpeg.exe']
    if (env.LOCALAPPDATA) known.push(paths.join(env.LOCALAPPDATA, 'Microsoft', 'WinGet', 'Links', executable))
    for (const candidate of known) if (exists(candidate)) return candidate
    for (const distribution of ['miniconda3', 'anaconda3']) {
      for (const base of [paths.join(userDirectory, distribution), paths.join(userDirectory, 'AppData', 'Local', distribution)]) {
        envRoots.push(base)
        try {
          for (const name of readDirectory(paths.join(base, 'envs'))) envRoots.push(paths.join(base, 'envs', name))
        } catch { /* Optional conda installation is absent or unreadable. */ }
      }
    }
  } else {
    for (const candidate of ['/usr/bin/ffmpeg', '/usr/local/bin/ffmpeg', '/opt/homebrew/bin/ffmpeg']) {
      if (exists(candidate)) return candidate
    }
  }

  for (const root of new Set(envRoots)) {
    const binaryDirectories = [paths.join(root, platform === 'win32' ? 'Scripts' : 'bin')]
    if (platform === 'win32') {
      binaryDirectories.push(paths.join(root, 'Lib', 'site-packages', 'imageio_ffmpeg', 'binaries'))
    } else {
      try {
        for (const version of readDirectory(paths.join(root, 'lib'))) {
          if (/^python\d/.test(version)) binaryDirectories.push(paths.join(root, 'lib', version, 'site-packages', 'imageio_ffmpeg', 'binaries'))
        }
      } catch { /* Optional Python environment is absent. */ }
    }
    for (const directory of binaryDirectories) {
      try {
        for (const name of readDirectory(directory).sort()) {
          if (!/^ffmpeg(?:[-.]|$)/i.test(name)) continue
          if (platform === 'win32' && !name.toLowerCase().endsWith('.exe')) continue
          const candidate = paths.join(directory, name)
          if (exists(candidate)) return candidate
        }
      } catch { /* Optional bundled binary directory is absent. */ }
    }
  }
  return null
}
