import 'package:path/path.dart' as p;
import 'package:sqflite/sqflite.dart';
import '../models/media_item.dart';

class HistoryDb {
  static Database? _db;

  static Future<Database> _getDb() async {
    if (_db != null) return _db!;
    final dir = await getDatabasesPath();
    final dbPath = p.join(dir, 'mediadrop.db');
    _db = await openDatabase(
      dbPath,
      version: 1,
      onCreate: (db, version) async {
        await db.execute(
          'CREATE TABLE downloads ('
          'id INTEGER PRIMARY KEY AUTOINCREMENT, '
          'title TEXT NOT NULL, '
          'source_url TEXT NOT NULL, '
          'file_path TEXT NOT NULL, '
          'platform TEXT NOT NULL, '
          'format TEXT NOT NULL, '
          'thumbnail TEXT NOT NULL, '
          'file_size_bytes INTEGER NOT NULL, '
          'created_at INTEGER NOT NULL)'
        );
      },
    );
    return _db!;
  }

  static Future<int> insert(DownloadRecord record) async {
    final db = await _getDb();
    return db.insert('downloads', record.toMap());
  }

  static Future<List<DownloadRecord>> listAll() async {
    final db = await _getDb();
    final rows = await db.query('downloads', orderBy: 'created_at DESC');
    return rows.map(DownloadRecord.fromMap).toList();
  }

  static Future<void> deleteById(int id) async {
    final db = await _getDb();
    await db.delete('downloads', where: 'id = ?', whereArgs: [id]);
  }

  static Future<void> clearAll() async {
    final db = await _getDb();
    await db.delete('downloads');
  }
}
