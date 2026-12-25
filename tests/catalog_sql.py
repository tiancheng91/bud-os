import sqlite3, re
db=sqlite3.connect(':memory:')
s=open('android/src/net/appsvc/bud/catalog/Library.kt').read()
for q in re.findall(r'db\.execSQL\("(CREATE TABLE (?:media|progress)[^"]+)"\)',s): db.execute(q)
db.execute("insert into media values ('a','old',0)")
db.execute("insert into progress values ('a',5321)")
for block in ('addMetadata', 'addTagging', 'addListening'):
 f=s.split('private fun '+block+'(')[1].split('\n    }')[0]
 for fields,queries in re.findall(r'for \(field in listOf\(([^)]+)\)\) \{([^}]+)\}',f):
  for col in re.findall(r'"([a-z_]+)"',fields):
   for query in re.findall(r'db\.execSQL\("([^"]+)"',queries):db.execute(query.replace('$field',col))
 for q in re.findall(r'db\.execSQL\("+((?:CREATE TABLE)[^"]+)"+\)',f): db.execute(q)
for q in re.findall(r'db\.execSQL\("(ALTER TABLE [^"]+question[^"]+)"',s):db.execute(q)
insert=re.search('"""(INSERT OR REPLACE INTO media[^"]+)"""',s).group(1)
stamp=['a','新名称',0,'晚安','芽芽','摇篮曲',2,532,46,'0/睡前/晚安/02.mp3','睡前/晚安','embedded','embedded','inferred','中文','儿歌','人声','舒缓','睡前']
db.execute(insert,stamp)
db.execute("insert or ignore into favorites values(?)",('a',))
db.execute("insert or ignore into favorites values(?)",('a',))
db.execute("insert or replace into manual_tags values(?,?,?,?,?,?,?,?,?,?)", ('a',)+('手动',)*9)
suggest=re.search('"""(UPDATE media SET ai_album=[^"]+)"""',s).group(1)
db.execute(suggest,['']*9+['v1','a','v1'])
db.execute(suggest,['repeat']*9+['v1','a','v1'])
assert db.execute("select ai_version,ai_album from media").fetchone()==('v1','')
db.execute(suggest,['new']*9+['v2','a','v2'])
assert db.execute("select ai_version,ai_album from media").fetchone()==('v2','new')
db.execute("INSERT OR IGNORE INTO listening VALUES(?,0,0,0)", ('a',))
for i, col in enumerate(('plays','plays','skips')):
 db.execute(f'UPDATE listening SET {col}={col}+1,last_played=max(last_played,?) WHERE identity=?',(1700001234000+i,'a'))
stamp[8]=47
db.execute(insert, stamp)
assert db.execute("select ai_version,ai_album,title from media").fetchone()==('','','新名称')
assert db.execute("select ms from progress where uri='a'").fetchone()==(5321,)
assert db.execute("select count(*) from favorites").fetchone()==(1,)
assert db.execute("select artist from manual_tags").fetchone()==('手动',)
assert db.execute('select plays,skips,last_played from listening').fetchone()==(2,1,1700001234002)
row=db.execute(re.search(r'val sql = """([^"]+)"""',s).group(1)).fetchone()
assert row[20:25]==('中文','儿歌','人声','舒缓','睡前') and len(row)==26
db.execute("delete from favorites where identity=?", ('a',))
assert db.execute("select count(*) from favorites").fetchone()==(0,)
print('PASS SQLite v1→v2→v3→v4→v5 schema, empty AI cache, version switch, file changed, favorites, overrides, play/skip history, metadata, progress')
