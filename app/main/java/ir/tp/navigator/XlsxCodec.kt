package ir.tp.navigator

import android.content.ContentResolver
import android.net.Uri
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object XlsxCodec {
    data class ImportResult(val inserted:Int,val duplicates:Int,val invalid:Int,val total:Int)

    fun import(uri:Uri, resolver:ContentResolver, db:TpDb):ImportResult {
        var sharedBytes:ByteArray?=null
        val sheetFile=java.io.File.createTempFile("tp_sheet_",".xml")
        try {
            resolver.openInputStream(uri).use { input ->
                requireNotNull(input){"فایل قابل خواندن نیست"}
                ZipInputStream(input).use { zip ->
                    var e=zip.nextEntry
                    while(e!=null){
                        when(e.name){
                            "xl/sharedStrings.xml" -> sharedBytes=zip.readBytes()
                            "xl/worksheets/sheet1.xml" -> java.io.FileOutputStream(sheetFile).use { zip.copyTo(it) }
                        }
                        e=zip.nextEntry
                    }
                }
            }
            if(sheetFile.length()==0L) error("برگه اول اکسل پیدا نشد")
        } catch(e:Exception) {
            sheetFile.delete()
            throw e
        }
        val shared=parseShared(sharedBytes)
        var header:Map<String,Int>?=null
        var inserted=0;var duplicates=0;var invalid=0;var total=0
        db.beginImport()
        var completed=false
        try {
        parseRows(sheetFile.inputStream(),shared) { row ->
            if(header==null){
                header=row.mapIndexed { i,v -> norm(v) to i }.toMap()
            } else if(row.any { it.isNotBlank() }) {
                total++
                val h=header!!
                fun col(vararg names:String)=names.firstNotNullOfOrNull { h[norm(it)] }
                fun value(i:Int?)=i?.let { row.getOrNull(it)?.trim().orEmpty() }.orEmpty()
                val code=col("کد تجهیز","کد","code","equipment code","tp code","شناسه")
                val name=col("نام تجهیز","نام","name","equipment name")
                val city=col("شهر","خرمشهر","city","location")
                val lat=col("Latitude","عرض جغرافیایی","lat")
                val lon=col("Longitude","طول جغرافیایی","lon","lng")
                val type=col("نوع تجهیز","type","equipment type","طبقه","category","tp")
                val status=col("وضعیت","status","وضعیت حفاظت")
                if(lat==null || lon==null) throw IllegalArgumentException("ستون‌های Latitude و Longitude در فایل پیدا نشدند")
                val latitude=parseCoordinate(value(lat)); val longitude=parseCoordinate(value(lon))
                if(latitude==null||longitude==null||latitude !in -90.0..90.0||longitude !in -180.0..180.0){invalid++}
                else {
                    val point=TpPoint(0,value(code),value(name),value(city).ifBlank{"خرمشهر"},
                        value(type).ifBlank{"tp"},value(status),latitude,longitude)
                    if(db.addPoint(point)) inserted++ else duplicates++
                }
            }
        }
        completed=true
        } finally { db.finishImport(completed); sheetFile.delete() }
        if(header==null) return ImportResult(0,0,0,0)
        db.logImport(total,inserted,duplicates,invalid)
        return ImportResult(inserted,duplicates,invalid,total)
    }

    private fun digitsToLatin(value:String):String = value
        .replace('۰','0').replace('۱','1').replace('۲','2').replace('۳','3').replace('۴','4')
        .replace('۵','5').replace('۶','6').replace('۷','7').replace('۸','8').replace('۹','9')
        .replace('٠','0').replace('١','1').replace('٢','2').replace('٣','3').replace('٤','4')
        .replace('٥','5').replace('٦','6').replace('٧','7').replace('٨','8').replace('٩','9')

    private fun parseCoordinate(value:String):Double? = digitsToLatin(value.trim()).replace('٫','.').toDoubleOrNull()

    private fun norm(s:String):String = digitsToLatin(s.trim().lowercase())
        .replace("ي","ی").replace("ك","ک").replace(" ","").replace("_","")

    private fun parseShared(bytes:ByteArray?):List<String> {
        if(bytes==null)return emptyList()
        val p=Xml.newPullParser();p.setInput(bytes.inputStream(),"UTF-8")
        val out= mutableListOf<String>();var inSi=false;var sb=StringBuilder()
        var event=p.eventType
        while(event!=XmlPullParser.END_DOCUMENT){
            if(event==XmlPullParser.START_TAG&&p.name=="si"){inSi=true;sb=StringBuilder()}
            else if(event==XmlPullParser.START_TAG&&p.name=="t"&&inSi){sb.append(p.nextText())}
            else if(event==XmlPullParser.END_TAG&&p.name=="si"){out+=sb.toString();inSi=false}
            event=p.next()
        }
        return out
    }

    private fun parseRows(input:java.io.InputStream,shared:List<String>,onRow:(List<String>)->Unit) {
        val p=Xml.newPullParser();p.setInput(input,"UTF-8")
        var row:MutableList<String>?=null
        var cellRef="";var cellType="";var cellValue=""
        var event=p.eventType
        try {
        while(event!=XmlPullParser.END_DOCUMENT){
            when(event){
                XmlPullParser.START_TAG -> when(p.name){
                    "row" -> row= mutableListOf()
                    "c" -> {cellRef=p.getAttributeValue(null,"r")?: "";cellType=p.getAttributeValue(null,"t")?: "";cellValue=""}
                    "v" -> cellValue=p.nextText()
                    "t" -> if(cellType=="inlineStr") cellValue+=p.nextText()
                }
                XmlPullParser.END_TAG -> when(p.name){
                    "c" -> {
                        val index=columnIndex(cellRef)
                        val target=row
                        if(target!=null&&index>=0){
                            while(target.size<=index)target.add("")
                            target[index]=if(cellType=="s") shared.getOrNull(cellValue.toIntOrNull()?:-1).orEmpty() else cellValue
                        }
                    }
                    "row" -> { row?.let { onRow(it.toList()) };row=null }
                }
            }
            event=p.next()
        }
        } finally { input.close() }
    }
    private fun columnIndex(ref:String):Int {
        var n=0
        for(ch in ref.takeWhile { it.isLetter() }) n=n*26+(ch.uppercaseChar()-'A'+1)
        return n-1
    }

    fun export(uri:Uri,resolver:ContentResolver,db:TpDb) {
        val out=resolver.openOutputStream(uri) ?: error("امکان ایجاد فایل وجود ندارد")
        ZipOutputStream(out).use { zip ->
            entry(zip,"[Content_Types].xml","""<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>""")
            entry(zip,"_rels/.rels","""<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
            entry(zip,"xl/workbook.xml","""<?xml version="1.0" encoding="UTF-8"?><workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="TP Data" sheetId="1" r:id="rId1"/></sheets></workbook>""")
            entry(zip,"xl/_rels/workbook.xml.rels","""<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""")
            zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            val w=BufferedWriter(OutputStreamWriter(zip,Charsets.UTF_8),64*1024)
            w.write("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?><worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
            val headers=listOf("کد تجهیز","نام تجهیز","شهر","نوع تجهیز","وضعیت","Latitude","Longitude","تاریخ اندازه‌گیری","پتانسیل","الکترود مرجع","توضیحات")
            writeRow(w,1,headers)
            val c=db.allForExport()
            var r=2
            while(c.moveToNext()){
                val vals=(0..10).map { c.getString(it).orEmpty() }
                writeRow(w,r++,vals)
            }
            c.close()
            w.write("</sheetData></worksheet>");w.flush();zip.closeEntry()
        }
    }
    private fun entry(zip:ZipOutputStream,name:String,content:String){zip.putNextEntry(ZipEntry(name));zip.write(content.toByteArray(Charsets.UTF_8));zip.closeEntry()}
    private fun writeRow(w:BufferedWriter,row:Int,values:List<String>){
        w.write("<row r=\"$row\">")
        values.forEachIndexed { i,v ->
            var n=i+1;var col=""
            while(n>0){val rem=(n-1)%26;col=('A'+rem)+col;n=(n-1)/26}
            val safe=v.filter { it=='\t' || it=='\n' || it=='\r' || it>=' ' }
            val escaped=safe.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&apos;")
            w.write("<c r=\"$col$row\" t=\"inlineStr\"><is><t xml:space=\"preserve\">$escaped</t></is></c>")
        }
        w.write("</row>")
    }
}
