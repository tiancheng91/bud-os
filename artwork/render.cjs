// Optional art export. The resource files are checked in, Android builds do not require Node.
const sharp = require('sharp')
const fs = require('fs')
process.chdir(__dirname)
const folder = '../android/res/'
const svg = fs.readFileSync('scene.svg', 'utf8')
const defs = svg.slice(svg.indexOf('<defs>'), svg.indexOf('</defs>') + 7)
function raster(name, w, h, body, viewBox = '0 0 '+w+' '+h) {
  const doc = '<svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" width="'+w+'" height="'+h+'" viewBox="'+viewBox+'">'+defs+body+'</svg>'
  return sharp(Buffer.from(doc)).png({palette:true, quality:96}).toFile(folder+name+'.png')
}
function use(id,w,h) {
  return '<use xlink:href="#'+id+'" width="'+w+'" height="'+h+'"/>'
}
async function render() {
  // Match BudView's three fixed crop boxes. The face, cheeks and shadow are painted live.
  await raster('drawable-nodpi/bud_body',360,218,use('bud-body',360,218),'10 115 240 145')
  await raster('drawable-nodpi/bud_head',360,270,use('bud-band',360,270)+use('bud-shell',360,270),'10 20 240 180')
  await raster('drawable-nodpi/bud_sprout',156,78,use('bud-sprout',156,78),'84 4 104 52')
  if (process.argv.includes('--layers')) return
  for (const [id,w,h] of [['bud',480,470],['field',480,444],['moon',380,380],['book',200,170],['chick',200,170],['radio',200,170]]) {
    await raster('drawable-nodpi/art_'+id,w,h,use(id,w,h))
  }
  // Only the face at launcher scale. The sprout and both ear pads stay within the safe circle.
  const face = use('bud-portrait',260,255)
  function portrait(scale,center) {
    return '<g transform="translate('+center+' '+center+') scale('+scale+') rotate(-6) translate(-130 -108)">'+face+'</g>'
  }
  await raster('drawable-nodpi/bud_face',432,432,portrait(1.01,216))
  await raster('mipmap-xxxhdpi/bud',192,192,'<rect width="192" height="192" rx="49" fill="#acf0dd"/>'+portrait(.724,96))
}
render().catch(e=>{ console.error(e);process.exitCode=1 })
