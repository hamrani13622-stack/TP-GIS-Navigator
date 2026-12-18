package ir.tp.navigator

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class TpPoint(val id: Long, val code: String, val name: String, val city: String, val type: String,
                   val status: String, val lat: Double, val lon: Double)
data class Measurement(val date: String, val potential: String, val electrode: String, val note: String)
data class ImportLog(val time:String,val total:Int,val inserted:Int,val duplicates:Int,val invalid:Int)

class TpDb(context: Context) : SQLiteOpenHelper(context, "tp_navigator.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE points(
            id INTEGER PRIMARY KEY AUTOINCREMENT, code TEXT NOT NULL DEFAULT '', name TEXT NOT NULL DEFAULT '',
            city TEXT NOT NULL DEFAULT '', type TEXT NOT NULL DEFAULT 'tp', status TEXT NOT NULL DEFAULT '',
            lat REAL NOT NULL, lon REAL NOT NULL, created_at INTEGER NOT NULL DEFAULT (strftime('%s','now')))""")
        db.execSQL("CREATE VIRTUAL TABLE point_rtree USING rtree(id,minLat,maxLat,minLon,maxLon)")
        db.execSQL("CREATE INDEX idx_points_code ON points(code)")
        db.execSQL("CREATE INDEX idx_points_identity ON points(code,lat,lon)")
        db.execSQL("CREATE INDEX idx_points_name ON points(name)")
        db.execSQL("CREATE INDEX idx_points_city ON points(city)")
        db.execSQL("CREATE INDEX idx_points_type ON points(type)")
        db.execSQL("""CREATE TABLE measurements(
            id INTEGER PRIMARY KEY AUTOINCREMENT, point_id INTEGER NOT NULL, date TEXT NOT NULL,
            potential TEXT NOT NULL, electrode TEXT NOT NULL DEFAULT '', note TEXT NOT NULL DEFAULT '',
            FOREIGN KEY(point_id) REFERENCES points(id) ON DELETE CASCADE)""")
        db.execSQL("CREATE INDEX idx_measurements_point ON measurements(point_id,date)")
        db.execSQL("""CREATE TABLE import_history(
            id INTEGER PRIMARY KEY AUTOINCREMENT, imported_at INTEGER NOT NULL,
            total_rows INTEGER NOT NULL, inserted_rows INTEGER NOT NULL,
            duplicate_rows INTEGER NOT NULL, invalid_rows INTEGER NOT NULL)""")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    fun beginImport() { writableDatabase.beginTransaction() }
    fun finishImport(success:Boolean) {
        if(success) writableDatabase.setTransactionSuccessful()
        writableDatabase.endTransaction()
    }

    @Synchronized fun addPoint(p: TpPoint): Boolean {
        val db = writableDatabase
        // Exact duplicate rule: same code AND same latitude AND same longitude only.
        if (p.code.isNotBlank()) {
            val c = db.rawQuery("SELECT id FROM points WHERE code=? AND lat=? AND lon=? LIMIT 1",
                arrayOf(p.code, p.lat.toString(), p.lon.toString()))
            val duplicate = c.moveToFirst(); c.close()
            if (duplicate) return false
        }
        val v = ContentValues().apply {
            put("code",p.code); put("name",p.name); put("city",p.city); put("type",p.type)
            put("status",p.status); put("lat",p.lat); put("lon",p.lon)
        }
        val id = db.insert("points",null,v)
        if (id > 0) db.execSQL("INSERT INTO point_rtree VALUES(?,?,?,?,?)", arrayOf(id,p.lat,p.lat,p.lon,p.lon))
        return id > 0
    }

    fun count(): Long = readableDatabase.rawQuery("SELECT COUNT(*) FROM points",null).use { if(it.moveToFirst()) it.getLong(0) else 0L }
    fun cities(): List<String> = distinct("city")
    fun types(): List<String> = distinct("type")
    fun statuses(): List<String> = distinct("status")
    fun measurementYears(): List<String> = readableDatabase.rawQuery("SELECT DISTINCT substr(date,1,4) FROM measurements WHERE date<>'' ORDER BY 1 DESC",null).use { c -> buildList { while(c.moveToNext()) add(c.getString(0)) } }
    private fun distinct(col:String):List<String> {
        require(col=="city" || col=="type" || col=="status")
        return readableDatabase.rawQuery("SELECT DISTINCT $col FROM points WHERE $col<>'' ORDER BY $col",null).use { c ->
            buildList { while(c.moveToNext()) add(c.getString(0)) }
        }
    }

    fun search(q:String, city:String="", type:String="", status:String="", year:String="", limit:Int=500):List<TpPoint> {
        val sql = StringBuilder("SELECT id,code,name,city,type,status,lat,lon FROM points WHERE 1=1")
        val args = mutableListOf<String>()
        if(q.isNotBlank()){ sql.append(" AND (code LIKE ? OR name LIKE ?)"); args += "%$q%"; args += "%$q%" }
        if(city.isNotBlank() && city!="همه شهرها"){sql.append(" AND city=?");args+=city}
        if(type.isNotBlank() && type!="همه تجهیزات"){sql.append(" AND type=?");args+=type}
        if(status.isNotBlank() && status!="همه وضعیت‌ها"){sql.append(" AND status=?");args+=status}
        if(year.isNotBlank() && year!="همه تاریخ‌ها"){sql.append(" AND EXISTS(SELECT 1 FROM measurements m WHERE m.point_id=points.id AND m.date LIKE ?)");args+="$year%"}
        sql.append(" ORDER BY code LIMIT ").append(limit.coerceIn(1,5000))
        return readableDatabase.rawQuery(sql.toString(),args.toTypedArray()).use { c -> readPoints(c) }
    }

    fun inBounds(south:Double,north:Double,west:Double,east:Double,city:String="",type:String="",status:String="",year:String="",limit:Int=3000):List<TpPoint> {
        val sql=StringBuilder("""SELECT p.id,p.code,p.name,p.city,p.type,p.status,p.lat,p.lon
            FROM point_rtree r JOIN points p ON p.id=r.id
            WHERE r.minLat<=? AND r.maxLat>=? AND r.minLon<=? AND r.maxLon>=?""")
        val args= mutableListOf(north.toString(),south.toString(),east.toString(),west.toString())
        if(city.isNotBlank()&&city!="همه شهرها"){sql.append(" AND p.city=?");args+=city}
        if(type.isNotBlank()&&type!="همه تجهیزات"){sql.append(" AND p.type=?");args+=type}
        if(status.isNotBlank()&&status!="همه وضعیت‌ها"){sql.append(" AND p.status=?");args+=status}
        if(year.isNotBlank()&&year!="همه تاریخ‌ها"){sql.append(" AND EXISTS(SELECT 1 FROM measurements m WHERE m.point_id=p.id AND m.date LIKE ?)");args+="$year%"}
        sql.append(" LIMIT ").append(limit.coerceIn(1,5000))
        return readableDatabase.rawQuery(sql.toString(),args.toTypedArray()).use { readPoints(it) }
    }

    private fun readPoints(c:android.database.Cursor):List<TpPoint> = buildList {
        while(c.moveToNext()) add(TpPoint(c.getLong(0),c.getString(1),c.getString(2),c.getString(3),
            c.getString(4),c.getString(5),c.getDouble(6),c.getDouble(7)))
    }

    fun importLogs():List<ImportLog> = readableDatabase.rawQuery(
        "SELECT imported_at,total_rows,inserted_rows,duplicate_rows,invalid_rows FROM import_history ORDER BY id DESC LIMIT 30",null
    ).use { c -> buildList {
        while(c.moveToNext()) add(ImportLog(java.text.SimpleDateFormat("yyyy/MM/dd HH:mm",java.util.Locale.getDefault()).format(java.util.Date(c.getLong(0)*1000)),
            c.getInt(1),c.getInt(2),c.getInt(3),c.getInt(4)))
    } }
    fun logImport(total:Int,inserted:Int,duplicates:Int,invalid:Int) {
        val v=ContentValues().apply {
            put("imported_at",System.currentTimeMillis()/1000);put("total_rows",total)
            put("inserted_rows",inserted);put("duplicate_rows",duplicates);put("invalid_rows",invalid)
        }
        writableDatabase.insert("import_history",null,v)
    }
    fun addMeasurement(pointId:Long,date:String,potential:String,electrode:String,note:String) {
        val v=ContentValues().apply { put("point_id",pointId);put("date",date);put("potential",potential);put("electrode",electrode);put("note",note) }
        writableDatabase.insert("measurements",null,v)
    }
    fun measurements(pointId:Long):List<Measurement> =
        readableDatabase.rawQuery("SELECT date,potential,electrode,note FROM measurements WHERE point_id=? ORDER BY id DESC",
            arrayOf(pointId.toString())).use { c -> buildList { while(c.moveToNext()) add(Measurement(c.getString(0),c.getString(1),c.getString(2),c.getString(3))) } }
    fun allForExport():android.database.Cursor = readableDatabase.rawQuery(
        """SELECT p.code,p.name,p.city,p.type,p.status,p.lat,p.lon,m.date,m.potential,m.electrode,m.note
           FROM points p LEFT JOIN measurements m ON p.id=m.point_id ORDER BY p.id,m.id""",null)
}
