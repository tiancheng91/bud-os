'use strict'
const el = id => document.getElementById(id)
const node = (tag, text, cls = '') => {
  const item = document.createElement(tag)
  item.textContent = text
  item.className = cls
  return item
}
const labels = {kids: '儿歌', music: '音乐', story: '故事'}
const jobs = []
let code = '', category = 'kids', library = [], limit = 60
let active = null, busy = false, cancel = false, committed = 0, bytes = 0
const size = n => n < 1048576 ? Math.ceil(n / 1024) + ' KB' : (n / 1048576).toFixed(1) + ' MB'
const statuses = {
  0: '连接中断，请检查设备传歌页', 400: '文件名或目录无效', 403: '连接码不正确或已过期',
  409: '重名、音频无效或目录不可写', 413: '文件为空或过大', 429: '设备忙，请稍后重试',
  507: '设备存储空间不足'
}
const reason = n => statuses[n] || '上传失败，请重试'
function setBusy(value) {
  busy = value
  for (const id of ['clear', 'reload', 'choose', 'folder', 'send']) el(id).disabled = value
  document.querySelectorAll('[data-cat]').forEach(b => b.disabled = value)
}
function renderLibrary() {
  const term = el('search').value.toLowerCase().trim()
  const found = library.filter(s => s.toLowerCase().includes(term))
  el('amount').textContent = library.length + ' 首'
  el('rows').replaceChildren()
  for (const entry of found.slice(0, limit)) {
    const [label, ...info] = entry.split(' · ')
    const li = node('li', '')
    const key = Object.keys(labels).find(k => labels[k] === label)
    if (key) li.append(node('span', label, 'tag ' + key))
    li.append(node('span', key ? info.join(' · ') : entry, 'track'))
    el('rows').append(li)
  }
  if (!found.length) el('rows').append(node('li', term ? '没有找到相关音频' : '还没有音频，上传后等设备扫描完成再刷新', 'empty'))
  el('more').hidden = found.length <= limit
}
async function refresh() {
  el('reload').disabled = true
  try {
    const res = await fetch('/list', {method:'POST', headers:{'X-Bud-Code':code}, cache:'no-store', redirect:'error'})
    if (!res.ok) throw Error(reason(res.status))
    library = await res.json()
    limit = 60
    renderLibrary()
    el('login').hidden = true
    el('workspace').hidden = false
    el('status').textContent = '已连接'
    el('status').classList.add('online')
  } finally { el('reload').disabled = busy }
}
el('pair').onsubmit = async e => {
  e.preventDefault()
  if (el('connect').disabled) return
  code = el('code').value
  el('code').value = ''
  el('connect').disabled = true
  el('error').textContent = ''
  try { await refresh() }
  catch (err) {
    code = ''
    el('error').textContent = err instanceof TypeError ? reason(0) : err.message
    el('code').focus()
  } finally { el('connect').disabled = false }
}
el('reload').onclick = () => refresh().catch(e => {
  el('message').textContent = e instanceof TypeError ? reason(0) : e.message
})
el('search').oninput = () => { limit = 60; renderLibrary() }
el('more').onclick = () => { limit += 60; renderLibrary() }
document.querySelectorAll('[data-cat]').forEach(button => {
  button.onclick = () => {
    category = button.dataset.cat
    document.querySelectorAll('[data-cat]').forEach(b => b.setAttribute('aria-pressed', b === button))
  }
})

function overall(current = 0) {
  const value = committed + current
  el('overall').max = bytes || 1
  el('overall').value = value
  el('total').textContent = Math.floor(value * 100 / (bytes || 1)) + '% · ' + size(value) + ' / ' + size(bytes)
}
function summarize() {
  const done = jobs.filter(j => j.done).length
  const failed = jobs.filter(j => j.failed).length
  el('queue').hidden = jobs.length === 0
  el('count').textContent = done + ' / ' + jobs.length + ' 首' + (failed ? ' · ' + failed + ' 失败' : '')
  el('send').hidden = busy || done === jobs.length
  el('send').textContent = failed === jobs.length - done ? '重试失败项' : done || failed ? '继续上传' : '开始上传'
  el('stop').hidden = !busy
  overall()
}
function append(file, path) {
  const parts = path.split('/')
  const name = parts.pop()
  let cat = category
  const root = Object.keys(labels).find(k => labels[k] === parts[0])
  if (root) { cat = root; parts.shift() }
  const folder = parts.join('/')
  const key = cat + '/' + folder + '/' + name
  if (!/\.(mp3|wav|m4a|flac|ogg)$/i.test(name) || !file.size || file.size > 128 * 1024 * 1024 ||
      parts.length > 8 || new Blob([folder]).size > 1024 || jobs.length >= 5000 || keys.has(key) ||
      [...parts,name].some(n => !n || n.trim() !== n || n.startsWith('.') || n.includes('..') ||
        /[\\:\x00-\x1f\x7f\u202e\ufffd]/.test(n) || new Blob([n]).size > 180)) return false
  const row = node('li','')
  const bar = node('progress','')
  bar.max = file.size
  bar.value = 0
  bar.setAttribute('aria-label', path)
  const title = node('div',[...parts,name].join('/'),'track')
  title.append(bar)
  const status = node('small',size(file.size))
  row.append(node('span',labels[cat],'tag '+cat), title, status)
  el('jobs').append(row)
  bytes += file.size
  keys.add(key)
  jobs.push({file, cat, name, folder, status, bar})
  return true
}
const keys = new Set()
async function* walk(entry, prefix = '', depth = 0) {
  if (depth > 9) throw Error('目录过深，请分批选择')
  if (entry.isFile) {
    const file = await new Promise((resolve,reject) => entry.file(resolve,reject))
    yield [file, prefix + file.name]
  } else if (entry.isDirectory) {
    const reader = entry.createReader()
    // Chromium can return only the first 100 entries in one batch.
    for (;;) {
      const children = await new Promise((resolve,reject) => reader.readEntries(resolve,reject))
      if (!children.length) break
      for (const child of children) yield* walk(child, prefix + entry.name + '/', depth+1)
    }
  }
}
async function collect(entries, files) {
  if (busy) return
  setBusy(true)
  let skipped = 0
  el('message').className = ''
  el('message').textContent = '正在读取文件…'
  try {
    if (entries.length) {
      for (const entry of entries) {
        for await (const [file, path] of walk(entry)) if (!append(file, path)) skipped++
      }
    } else {
      for (const f of files) if (!append(f, f.webkitRelativePath || f.name)) skipped++
    }
    el('message').textContent = skipped ? '已跳过 ' + skipped + ' 项，请检查格式、大小、目录层级或重复文件。' : ''
  } catch { el('message').textContent = '部分目录读取失败，请使用「选择文件夹」或分批选择。' }
  finally { setBusy(false); summarize() }
}
el('choose').onclick = () => el('files').click()
el('folder').onclick = () => el('directory').click()
el('folder').hidden = !('webkitdirectory' in el('directory'))
for (const id of ['files','directory']) el(id).onchange = e => {
  const files = [...e.target.files]
  e.target.value = ''
  collect([], files)
}
const drop = el('drop')
for (const event of ['dragover','drop']) window.addEventListener(event, e => e.preventDefault())
drop.ondragover = e => {
  e.preventDefault()
  e.dataTransfer.dropEffect = busy ? 'none' : 'copy'
  if (!busy) drop.classList.add('over')
}
drop.ondragleave = () => drop.classList.remove('over')
drop.ondrop = e => {
  e.preventDefault()
  drop.classList.remove('over')
  const entries = [...e.dataTransfer.items].map(i => i.webkitGetAsEntry?.()).filter(Boolean)
  collect(entries, [...e.dataTransfer.files])
}
el('clear').onclick = () => {
  jobs.length = bytes = committed = 0
  keys.clear()
  el('jobs').replaceChildren()
  el('message').textContent = ''
  summarize()
}
function upload(j) {
  return new Promise(resolve => {
    active = new XMLHttpRequest()
    active.open('POST','/upload')
    active.timeout = 150000
    active.setRequestHeader('X-Bud-Code',code)
    active.setRequestHeader('X-Bud-Category',j.cat)
    active.setRequestHeader('X-Bud-Name',encodeURIComponent(j.name))
    active.setRequestHeader('X-Bud-Folder',encodeURIComponent(j.folder))
    active.upload.onprogress = event => {
      const loaded = Math.min(j.file.size,event.loaded)
      j.bar.value = loaded
      overall(loaded)
      j.status.textContent = loaded === j.file.size ? '设备写入中…' : Math.floor(100*loaded/j.file.size)+'%'
    }
    active.onloadend = e => resolve(e.target.status)
    active.send(j.file)
  })
}
el('stop').onclick = () => { cancel = true; active?.abort() }
el('send').onclick = async () => {
  if (busy) return
  cancel = false
  setBusy(true)
  summarize()
  el('message').className = ''
  el('message').textContent = ''
  try {
    const pending = jobs.filter(j => !j.done)
    let done = jobs.length - pending.length
    for (const j of pending) {
      if (cancel) break
      j.failed = false
      j.status.className = ''
      j.status.textContent = '准备上传…'
      const result = await upload(j)
      active = null
      if (result === 201) {
        j.done = true
        j.status.className = 'done'
        j.status.textContent = '已接收 ✓'
        committed += j.file.size
        j.bar.value = j.file.size
        el('count').textContent = (++done) + ' / ' + jobs.length + ' 首'
      } else {
        j.failed = !cancel
        j.bar.value = 0
        j.status.className = 'failed'
        j.status.textContent = cancel ? '已取消' : reason(result)
        if ([0,403,429,507].includes(result)) {
          if (!cancel) el('message').textContent = reason(result)
          break
        }
      }
      overall()
    }
    if (!el('message').textContent && done) {
      el('message').className = 'success'
      el('message').textContent = '已接收的音频将在设备扫描后出现，请稍后刷新曲库。'
    }
  } finally {
    active = null
    setBusy(false)
    summarize()
  }
}
