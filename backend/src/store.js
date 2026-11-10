'use strict';
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');

const MAX_VERSIONS = 50;
const MAX_RELEASES = 5;
const MAX_POSTS = 1000;

/** Добавляет новые настройки в конфиги, сохранённые старыми версиями редактора. */
function fillDefaults(config, defaults) {
  const out = { ...config };
  for (const [k, v] of Object.entries(defaults)) {
    if (out[k] === undefined) out[k] = structuredClone(v);
    else if (v && typeof v === 'object' && !Array.isArray(v) && out[k] && typeof out[k] === 'object' && !Array.isArray(out[k]) && k !== 'advancedOverlay') out[k] = fillDefaults(out[k], v);
  }
  return out;
}

class Store {
  constructor(dataDir, defaults) {
    this.dataDir = dataDir;
    this.defaults = defaults;
    this.file = path.join(dataDir, 'state.json');
    this.mediaDir = path.join(dataDir, 'media');
    this.apkDir = path.join(dataDir, 'apk');
    fs.mkdirSync(this.mediaDir, { recursive: true });
    fs.mkdirSync(this.apkDir, { recursive: true });
    if (fs.existsSync(this.file)) {
      this.state = JSON.parse(fs.readFileSync(this.file, 'utf8'));
      this.state.draft = fillDefaults(this.state.draft, defaults);
      this.state.releases = this.state.releases || [];
      this.state.publishedUpdate = this.state.publishedUpdate || null;
      this.state.posts = this.state.posts || [];
      this.state.nextPostId = this.state.nextPostId || 1;
    } else {
      this.state = { draft: structuredClone(defaults), versions: [], nextVersion: 1, releases: [], publishedUpdate: null, posts: [], nextPostId: 1 };
      this.save();
    }
  }

  save() {
    const tmp = `${this.file}.${process.pid}.tmp`;
    fs.writeFileSync(tmp, JSON.stringify(this.state));
    fs.renameSync(tmp, this.file);
  }

  get draft() { return this.state.draft; }

  get published() {
    const { versions } = this.state;
    return versions.length ? versions[versions.length - 1].config : null;
  }

  setDraft(config) { this.state.draft = config; this.save(); }

  publish(config, note = '') {
    const version = this.state.nextVersion++;
    const published = { ...structuredClone(config), version, publishedAt: new Date().toISOString() };
    this.state.versions.push({ version, publishedAt: published.publishedAt, note, config: published });
    this.state.versions = this.state.versions.slice(-MAX_VERSIONS);
    this.state.draft = structuredClone(published);
    this.save();
    return published;
  }

  listVersions() {
    return this.state.versions.map(({ version, publishedAt, note }) => ({ version, publishedAt, note })).reverse();
  }

  getVersion(version) {
    const v = this.state.versions.find((x) => x.version === version);
    return v ? fillDefaults(v.config, this.defaults) : null;
  }

  get posts() {
    return [...this.state.posts].sort((a, b) => (Date.parse(b.createdAt) || 0) - (Date.parse(a.createdAt) || 0) || b.id - a.id);
  }

  addPost({ title, text, url = '', notify = false, news = false }) {
    const post = { id: this.state.nextPostId++, title: title.trim(), text: text.trim(), url, notify: notify === true, news: news === true, createdAt: new Date().toISOString() };
    this.state.posts = [post, ...this.state.posts].slice(0, MAX_POSTS);
    this.save();
    return post;
  }

  deletePost(id) {
    const before = this.state.posts.length;
    this.state.posts = this.state.posts.filter((p) => p.id !== id);
    if (this.state.posts.length !== before) this.save();
    return this.state.posts.length !== before;
  }

  upsertTelegramPost(post) {
    // Forum links and ordinary message links identify the same Telegram post.
    const canonical = (url) => String(url || '').replace(/(https:\/\/t\.me\/[^/]+)\/\d+\/(\d+)(?=[?#]|$)/, '$1/$2');
    const existing = this.state.posts.find((item) => canonical(item.url) === canonical(post.url));
    if (!existing) {
      const created = this.addPost(post);
      if (post.createdAt) { created.createdAt = post.createdAt; this.save(); }
      return created;
    }
    if (existing.title !== post.title || existing.text !== post.text || (post.createdAt && existing.createdAt !== post.createdAt)) {
      existing.title = post.title; existing.text = post.text; existing.news = true;
      if (post.createdAt) existing.createdAt = post.createdAt;
      this.save();
    }
    return existing;
  }

  get releases() { return this.state.releases; }

  get publishedUpdate() { return this.state.publishedUpdate; }

  /** Новая сборка попадает в список, но клиенты её не видят до публикации. */
  addRelease(release) {
    this.state.releases = this.state.releases.filter((r) => r.versionCode !== release.versionCode);
    this.state.releases.push(release);
    this.state.releases.sort((a, b) => b.versionCode - a.versionCode);
    const keep = new Set([this.state.publishedUpdate?.versionCode, this.state.publishedUpdate?.androidVersionCode, this.state.publishedUpdate?.windowsRelease?.versionCode]);
    const removed = this.state.releases.filter((r, i) => i >= MAX_RELEASES && !keep.has(r.versionCode));
    this.state.releases = this.state.releases.filter((r) => !removed.includes(r));
    this.save();
    for (const r of removed) {
      if (!this.state.releases.some((x) => x.sha256 === r.sha256)) fs.rmSync(path.join(this.apkDir, `${r.sha256}.apk`), { force: true });
      if (r.windows && !this.state.releases.some((x) => x.windows && x.windows.sha256 === r.windows.sha256)) fs.rmSync(path.join(this.apkDir, `${r.windows.sha256}.msi`), { force: true });
    }
  }

  attachWindows(versionCode, file) {
    const release = this.state.releases.find((r) => r.versionCode === versionCode);
    const old = release.windows;
    release.windows = file;
    this.save();
    if (old && old.sha256 !== file.sha256 && !this.state.releases.some((x) => x.windows && x.windows.sha256 === old.sha256)) fs.rmSync(path.join(this.apkDir, `${old.sha256}.msi`), { force: true });
    return release;
  }

  isWithdrawnApk(filename) { return this.state.withdrawnApks?.includes(filename) === true; }

  publishUpdate(update) {
    for (const candidate of [this.state.publishedUpdate, update]) {
      if (candidate?.androidVersionCode === undefined) continue;
      const release = this.state.releases.find((r) => r.versionCode === candidate.versionCode);
      if (!release) continue;
      const filename = `${release.sha256}.apk`;
      if (!this.isWithdrawnApk(filename)) (this.state.withdrawnApks ??= []).push(filename);
    }
    this.state.publishedUpdate = update;
    this.save();
  }

  saveMedia(buffer, ext) {
    const name = `${crypto.createHash('sha256').update(buffer).digest('hex').slice(0, 32)}.${ext}`;
    fs.writeFileSync(path.join(this.mediaDir, name), buffer);
    return name;
  }
}

module.exports = { Store };
