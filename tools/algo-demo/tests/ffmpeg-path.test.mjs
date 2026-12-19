import test from 'node:test'
import assert from 'node:assert/strict'
import { win32 } from 'node:path'
import { resolveFfmpeg } from '../ffmpeg-path.mjs'

const projectRoot = 'D:\\demo repo'
const bundled = win32.join(projectRoot, 'tools', 'algo-demo', 'bin', 'ffmpeg.exe')
const pythonBinaryDir = win32.join(projectRoot, 'algorithm', '.venv', 'Lib', 'site-packages', 'imageio_ffmpeg', 'binaries')
const pythonBinary = win32.join(pythonBinaryDir, 'ffmpeg-win-x86_64-v9.0.2.exe')

function resolve(files, env = {}, directories = {}) {
  return resolveFfmpeg({
    env, platform: 'win32', projectRoot, userDirectory: 'C:\\Users\\demo',
    exists: (file) => files.includes(file),
    readDirectory: (directory) => directories[directory] || [],
  })
}

test('project bundled ffmpeg works without PATH or activated Python', () => {
  assert.equal(resolve([bundled]), bundled)
})

test('project venv discovers current imageio binary names', () => {
  assert.equal(resolve([pythonBinary], {}, { [pythonBinaryDir]: ['README.md', 'ffmpeg-win-x86_64-v9.0.2.exe'] }), pythonBinary)
})

test('explicit binary takes precedence and a bad explicit path is reported missing', () => {
  const explicit = 'D:\\custom path\\ffmpeg.exe'
  assert.equal(resolve([bundled, explicit], { FFMPEG_BIN: `"${explicit}"` }), explicit)
  assert.equal(resolve([bundled], { FFMPEG_BIN: explicit }), null)
})

test('PATH commands resolve to existing paths rather than claiming every command exists', () => {
  const binary = 'D:\\system tools\\ffmpeg.exe'
  assert.equal(resolve([binary], { Path: 'D:\\other;"D:\\system tools"' }), binary)
  assert.equal(resolve([], { PATH: 'D:\\missing' }), null)
})

test('active Python environments discover version-independent bundled binaries', () => {
  const envRoot = 'E:\\python-env'
  const directory = win32.join(envRoot, 'Lib', 'site-packages', 'imageio_ffmpeg', 'binaries')
  const binary = win32.join(directory, 'ffmpeg-win-x86_64-v8.0.exe')
  assert.equal(resolve([binary], { VIRTUAL_ENV: envRoot }, { [directory]: ['ffmpeg-win-x86_64-v8.0.exe'] }), binary)
})

test('POSIX virtualenv binary discovery supports installed Python versions', () => {
  const directory = '/demo/algorithm/.venv/lib/python3.13/site-packages/imageio_ffmpeg/binaries'
  const binary = directory + '/ffmpeg-linux-x86_64-v7.0.2'
  assert.equal(resolveFfmpeg({
    env: {}, platform: 'linux', projectRoot: '/demo', userDirectory: '/user',
    exists: (file) => file === binary,
    readDirectory: (dir) => dir === '/demo/algorithm/.venv/lib' ? ['python3.13']
      : dir === directory ? ['ffmpeg-linux-x86_64-v7.0.2'] : [],
  }), binary)
})
