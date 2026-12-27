/* One-time, reviewable mechanical migration of authored presentation defaults.
 * Does not touch dynamic player input, commands, permissions, prices or storage. */
const fs = require('fs');
const path = require('path');
const root = path.resolve(__dirname, '../..');
const colors = { EF4444: 'FB7185', F87171: '7DD3FC', F97316: '67E8F9',
  '84CC16': 'B9F541', '22C55E': 'B9F541', '4ADE80': 'B9F541' };
function visit(dir) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const file = path.join(dir, entry.name);
    if (entry.isDirectory()) { visit(file); continue; }
    if (!file.endsWith('.yml') && !file.endsWith('.java')) continue;
    const old = fs.readFileSync(file, 'utf8');
    let value = old.replace(/#(EF4444|F87171|F97316|84CC16|22C55E|4ADE80)\b/gi,
      (_, hex) => '#' + colors[hex.toUpperCase()]);
    value = value.replace(/<gradient:(?:#[0-9a-f]{6}:?)+>/gi, '<gradient:#7DD3FC:#67E8F9:#B9F541>');
    if (file.endsWith('.java') && file.includes(path.sep + 'menu' + path.sep)) {
      value = value.replace(/<gray>/g, '<muted>').replace(/<\/gray>/g, '</muted>')
        .replace(/<white>/g, '<body>').replace(/<\/white>/g, '</body>')
        .replace(/<dark_gray>/g, '<muted>').replace(/<\/dark_gray>/g, '</muted>');
      value = value.replace(/"<orange>([^"\n]*)"/g, (whole, body) =>
        /restart|requires|cost|price|offences|warning|paid|changed/i.test(body) ? whole
          : '"<aqua>' + body.replace(/<\/orange>/g, '</aqua>') + '"');
      value = value.split(/\r?\n/).map(line => line.includes('<aqua>') && !line.includes('<orange>')
        ? line.replace(/<\/orange>/g, '</aqua>') : line).join('\n');
    }
    if (file.endsWith('.yml')) {
      value = value.split(/\r?\n/).map(line => {
        if (/^\s*#/.test(line)) return line;
        const menu = /(?:menu|editor|setup)\.yml$/.test(file);
        if (menu && /^\s*(?:[\w-]*title[\w-]*):\s*"/.test(line)) {
          line = line.replace(/<(?:gradient:[^>]+|\/?(?:red|green|orange|lime|heading|body|gray|white|dark_gray|aqua))>/g,
            tag => tag.startsWith('</') ? '</title>' : '<title>').replace(/<\/gradient>/g, '</title>');
        } else if (menu && /^\s*[\w-]*name:\s*"/.test(line)) {
          if (!/^\s*(?:confirm|action-close|cancel|empty|disabled|record|failure)[\w-]*name:/.test(line))
            line = line.replace(/<orange>/g, '<aqua>').replace(/<\/orange>/g, '</aqua>');
        }
        if (menu) {
          line = line.replace(/^(\s*(?:previous|next|back)-material:)\s*\w+/, '$1 ARROW');
          line = line.replace(/^(\s*close-material:)\s*\w+/, '$1 LIGHT_GRAY_DYE');
          if (/^\s*close-name:/.test(line)) line = line.replace(/<red>/g, '<muted>').replace(/<\/red>/g, '</muted>');
          line = line.replace(/^(\s*filler-material:)\s*BLACK_STAINED_GLASS_PANE/, '$1 GRAY_STAINED_GLASS_PANE');
        }
        return line.replace(/<gray>/g, '<muted>').replace(/<\/gray>/g, '</muted>')
          .replace(/<dark_gray>/g, '<muted>').replace(/<\/dark_gray>/g, '</muted>')
          .replace(/<white>/g, '<body>').replace(/<\/white>/g, '</body>');
      }).join('\n');
    }
    if (old !== value) fs.writeFileSync(file, value);
  }
}
visit(path.join(root, 'src/main/resources'));
visit(path.join(root, 'src/main/java'));
