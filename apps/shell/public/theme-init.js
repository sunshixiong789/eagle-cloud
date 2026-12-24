try {
  const saved = localStorage.getItem('color-scheme');
  const meta = document.querySelector('meta[name="color-scheme"]');
  if (meta) {
    meta.setAttribute('content', saved === 'light' || saved === 'dark' ? saved : 'light dark');
  }
} catch {
  // 隐私模式下忽略 localStorage 访问受限
}
