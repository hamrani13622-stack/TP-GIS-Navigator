package ir.tp.navigator

import android.app.AlertDialog
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import android.text.Editable
import android.text.TextWatcher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.core.view.setPadding
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Color
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private lateinit var db:TpDb
    private lateinit var map:MapView
    private lateinit var countLabel:TextView
    private lateinit var search:EditText
    private lateinit var citySpinner:Spinner
    private lateinit var typeSpinner:Spinner
    private lateinit var statusSpinner:Spinner
    private lateinit var yearSpinner:Spinner
    private lateinit var list:LinearLayout
    private lateinit var mapOverlay:TpCircleOverlay
    private val worker=Executors.newSingleThreadExecutor()
    private var selectedCity="همه شهرها"
    private var selectedType="همه تجهیزات"
    private var selectedStatus="همه وضعیت‌ها"
    private var selectedYear="همه تاریخ‌ها"

    private val importPicker=registerForActivityResult(ActivityResultContracts.OpenDocument()){ uri ->
        if(uri!=null) importFile(uri)
    }
    private val exportPicker=registerForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")){ uri ->
        if(uri!=null) exportFile(uri)
    }
    private val backupPicker=registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")){ uri ->
        if(uri!=null) backupDatabase(uri)
    }
    private val restorePicker=registerForActivityResult(ActivityResultContracts.OpenDocument()){ uri ->
        if(uri!=null) restoreDatabase(uri)
    }

    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        Configuration.getInstance().userAgentValue=packageName
        db=TpDb(this)
        buildUi()
        refreshFilters()
        refreshAll()
    }

    private fun buildUi(){
        val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(Color.rgb(248,249,251))}
        val toolbar=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;setPadding(8)}
        toolbar.addView(TextView(this).apply{text="TP Navigator";textSize=20f;setTextColor(Color.BLACK);setPadding(8)},LinearLayout.LayoutParams(0,48,1f))
        val import=button("ورود Excel"){importPicker.launch(arrayOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet","application/octet-stream"))}
        val export=button("خروجی Excel"){exportPicker.launch("TP_Navigator.xlsx")}
        toolbar.addView(import);toolbar.addView(export);root.addView(toolbar)
        val backupBar=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        backupBar.addView(button("پشتیبان‌گیری"){backupPicker.launch("TP_Navigator_Backup.db")},LinearLayout.LayoutParams(0,44,1f))
        backupBar.addView(button("بازیابی پشتیبان"){restorePicker.launch(arrayOf("application/octet-stream","application/x-sqlite3","*/*"))},LinearLayout.LayoutParams(0,44,1f))
        backupBar.addView(button("سوابق ورود"){showImportHistory()},LinearLayout.LayoutParams(0,44,1f))
        root.addView(backupBar)

        search=EditText(this).apply{hint="جست‌وجوی کد یا نام تجهیز";singleLine=true;setPadding(12)}
        root.addView(search,LinearLayout.LayoutParams(-1,48))
        val filters=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        citySpinner=Spinner(this);typeSpinner=Spinner(this)
        filters.addView(citySpinner,LinearLayout.LayoutParams(0,48,1f))
        filters.addView(typeSpinner,LinearLayout.LayoutParams(0,48,1f))
        root.addView(filters)
        val filters2=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
        statusSpinner=Spinner(this);yearSpinner=Spinner(this)
        filters2.addView(statusSpinner,LinearLayout.LayoutParams(0,48,1f))
        filters2.addView(yearSpinner,LinearLayout.LayoutParams(0,48,1f))
        root.addView(filters2)
        countLabel=TextView(this).apply{textSize=13f;setTextColor(Color.DKGRAY);setPadding(8);text="تعداد رکوردها: ۰"}
        root.addView(countLabel)
        map=MapView(this).apply{
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            controller.setZoom(13.5)
            controller.setCenter(GeoPoint(30.425,48.19))
            setUseDataConnection(true)
        }
        mapOverlay=TpCircleOverlay()
        map.overlays.add(mapOverlay)
        root.addView(map,LinearLayout.LayoutParams(-1,0,1.2f))
        val listTitle=TextView(this).apply{text="فهرست نقاط (برای ثبت اندازه‌گیری روی نقطه بزنید)";textSize=14f;setTextColor(Color.BLACK);setPadding(10)}
        root.addView(listTitle)
        val scroll=ScrollView(this)
        list=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        scroll.addView(list)
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,0.8f))
        setContentView(root)

        search.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){refreshList()}
            override fun afterTextChanged(s:Editable?){}
        })
        citySpinner.onItemSelectedListener=spinnerListener { selectedCity=it;refreshAll() }
        typeSpinner.onItemSelectedListener=spinnerListener { selectedType=it;refreshAll() }
        statusSpinner.onItemSelectedListener=spinnerListener { selectedStatus=it;refreshAll() }
        yearSpinner.onItemSelectedListener=spinnerListener { selectedYear=it;refreshAll() }
        map.addMapListener(object:org.osmdroid.events.MapListener{
            override fun onScroll(event:org.osmdroid.events.ScrollEvent?):Boolean{refreshMap();return true}
            override fun onZoom(event:org.osmdroid.events.ZoomEvent?):Boolean{refreshMap();return true}
        })
    }

    private fun spinnerListener(onSelect:(String)->Unit)=object:AdapterView.OnItemSelectedListener{
        override fun onNothingSelected(parent:AdapterView<*>?){}
        override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long){(parent?.getItemAtPosition(position) as? String)?.let(onSelect)}
    }
    private fun button(label:String,action:()->Unit)=Button(this).apply{text=label;textSize=12f;setOnClickListener{action()}}
    private fun refreshFilters(){
        val cities=listOf("همه شهرها")+db.cities()
        val types=listOf("همه تجهیزات")+db.types()
        val statuses=listOf("همه وضعیت‌ها")+db.statuses()
        val years=listOf("همه تاریخ‌ها")+db.measurementYears()
        citySpinner.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,cities)
        typeSpinner.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,types)
        statusSpinner.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,statuses)
        yearSpinner.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,years)
        citySpinner.setSelection(0);typeSpinner.setSelection(0);statusSpinner.setSelection(0);yearSpinner.setSelection(0)
    }
    private fun refreshAll(){countLabel.text="تعداد رکوردها: ${db.count()}";refreshList();refreshMap()}
    private fun refreshList(){
        val query=search.text?.toString().orEmpty()
        val city=selectedCity;val type=selectedType;val status=selectedStatus;val year=selectedYear
        worker.execute {
            val points=db.search(query,city,type,status,year,120)
            runOnUiThread{
                list.removeAllViews()
                points.forEach { p ->
                    val row=TextView(this).apply{
                        text="${p.code.ifBlank{"بدون کد"}}  |  ${p.name}  |  ${p.city}\n${p.lat}, ${p.lon}"
                        textSize=13f;setTextColor(Color.DKGRAY);setPadding(12)
                        setBackgroundColor(Color.WHITE)
                        setOnClickListener{showMeasurements(p)}
                    }
                    list.addView(row,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=2})
                }
                if(points.isEmpty()) list.addView(TextView(this).apply{text="رکوردی یافت نشد";setPadding(12)})
            }
        }
    }
    private fun refreshMap(){
        if(!::mapOverlay.isInitialized)return
        val box=map.boundingBox
        worker.execute{
            val points=db.inBounds(box.latSouth,box.latNorth,box.lonWest,box.lonEast,selectedCity,selectedType,selectedStatus,selectedYear,2500)
            runOnUiThread{mapOverlay.points=points;map.invalidate()}
        }
    }
    private fun importFile(uri:android.net.Uri){
        Toast.makeText(this,"ورود فایل آغاز شد؛ لطفاً برنامه را نبندید.",Toast.LENGTH_LONG).show()
        worker.execute{
            try{
                val result=XlsxCodec.import(uri,contentResolver,db)
                runOnUiThread{
                    refreshFilters();refreshAll()
                    AlertDialog.Builder(this).setTitle("پایان ورود اطلاعات")
                        .setMessage("کل ردیف‌ها: ${result.total}\nثبت‌شده: ${result.inserted}\nتکراری دقیق: ${result.duplicates}\nمختصات نامعتبر: ${result.invalid}")
                        .setPositiveButton("باشه",null).show()
                }
            }catch(e:Exception){
                runOnUiThread{AlertDialog.Builder(this).setTitle("خطا در ورود اکسل").setMessage(e.message?: "فایل قابل پردازش نیست").setPositiveButton("باشه",null).show()}
            }
        }
    }
    private fun exportFile(uri:android.net.Uri){
        worker.execute{
            try{
                XlsxCodec.export(uri,contentResolver,db)
                runOnUiThread{Toast.makeText(this,"فایل Excel ذخیره شد.",Toast.LENGTH_LONG).show()}
            }catch(e:Exception){
                runOnUiThread{Toast.makeText(this,"خطا: ${e.message}",Toast.LENGTH_LONG).show()}
            }
        }
    }
    private fun showImportHistory(){
        val logs=db.importLogs()
        val message=if(logs.isEmpty())"هنوز فایلی وارد نشده است." else logs.joinToString("\\n\\n") {
            "${it.time}\nکل: ${it.total} | ثبت: ${it.inserted} | تکراری: ${it.duplicates} | نامعتبر: ${it.invalid}"
        }
        AlertDialog.Builder(this).setTitle("سوابق ورود فایل Excel").setMessage(message).setPositiveButton("بستن",null).show()
    }

    private fun backupDatabase(uri:android.net.Uri){
        worker.execute{
            try{
                db.close()
                val source=getDatabasePath("tp_navigator.db")
                contentResolver.openOutputStream(uri)?.use { out -> source.inputStream().use { it.copyTo(out) } }
                    ?: throw IllegalStateException("فایل مقصد باز نشد")
                db=TpDb(this)
                runOnUiThread{Toast.makeText(this,"پشتیبان ذخیره شد.",Toast.LENGTH_LONG).show()}
            }catch(e:Exception){
                db=TpDb(this)
                runOnUiThread{Toast.makeText(this,"خطا در پشتیبان‌گیری: ${e.message}",Toast.LENGTH_LONG).show()}
            }
        }
    }
    private fun restoreDatabase(uri:android.net.Uri){
        AlertDialog.Builder(this).setTitle("بازیابی اطلاعات")
            .setMessage("اطلاعات فعلی برنامه با نسخه پشتیبان جایگزین می‌شود. ادامه می‌دهید؟")
            .setNegativeButton("انصراف",null).setPositiveButton("بازیابی"){_,_->worker.execute{
                try{
                    val temp=java.io.File(cacheDir,"restore_tp.db")
                    contentResolver.openInputStream(uri)?.use { input -> temp.outputStream().use { input.copyTo(it) } }
                        ?: throw IllegalStateException("فایل انتخاب‌شده خوانده نشد")
                    val check=android.database.sqlite.SQLiteDatabase.openDatabase(temp.absolutePath,null,android.database.sqlite.SQLiteDatabase.OPEN_READONLY)
                    check.rawQuery("SELECT COUNT(*) FROM points",null).use { if(!it.moveToFirst()) throw IllegalStateException("فایل پشتیبان معتبر نیست") }
                    check.close()
                    db.close()
                    val target=getDatabasePath("tp_navigator.db")
                    temp.copyTo(target,true);temp.delete()
                    db=TpDb(this)
                    runOnUiThread{refreshFilters();refreshAll();Toast.makeText(this,"بازیابی انجام شد.",Toast.LENGTH_LONG).show()}
                }catch(e:Exception){
                    db=TpDb(this)
                    runOnUiThread{Toast.makeText(this,"بازیابی ناموفق بود: ${e.message}",Toast.LENGTH_LONG).show()}
                }
            }}.show()
    }

    private fun showMeasurements(p:TpPoint){
        val fields= listOf(EditText(this).apply{hint="تاریخ اندازه‌گیری (مثلاً 1405/09/26)"},
            EditText(this).apply{hint="پتانسیل (mV)"},
            EditText(this).apply{hint="نوع الکترود مرجع (مثلاً Cu/CuSO4)"},
            EditText(this).apply{hint="توضیحات"})
        val layout=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(18)}
        fields.forEach{layout.addView(it,LinearLayout.LayoutParams(-1,48))}
        val history=db.measurements(p.id).take(5).joinToString("\n"){"${it.date}: ${it.potential} mV (${it.electrode})"}
        AlertDialog.Builder(this).setTitle("اندازه‌گیری حفاظت کاتدی\n${p.code} ${p.name}")
            .setMessage(if(history.isBlank())"سابقه‌ای ثبت نشده است." else "آخرین اندازه‌گیری‌ها:\n$history")
            .setView(layout).setNegativeButton("بستن",null)
            .setPositiveButton("ثبت اندازه‌گیری"){_,_->
                if(fields[0].text.isNotBlank()&&fields[1].text.isNotBlank()){
                    db.addMeasurement(p.id,fields[0].text.toString(),fields[1].text.toString(),fields[2].text.toString(),fields[3].text.toString())
                    Toast.makeText(this,"اندازه‌گیری ثبت شد.",Toast.LENGTH_SHORT).show()
                }else Toast.makeText(this,"تاریخ و پتانسیل الزامی است.",Toast.LENGTH_LONG).show()
            }.show()
    }

    override fun onResume(){super.onResume();if(::map.isInitialized)map.onResume()}
    override fun onPause(){if(::map.isInitialized)map.onPause();super.onPause()}
    override fun onDestroy(){worker.shutdown();db.close();super.onDestroy()}

    private inner class TpCircleOverlay:Overlay(){
        var points:List<TpPoint> = emptyList()
        private val paints=HashMap<String,Paint>()
        private val edge=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=Color.WHITE;style=Paint.Style.STROKE;strokeWidth=2f}
        private fun paintFor(type:String):Paint = paints.getOrPut(type){
            val hue=((type.hashCode().toLong() and 0x7fffffffL)%360).toFloat()
            val color=android.graphics.Color.HSVToColor(floatArrayOf(hue,0.78f,0.82f))
            Paint(Paint.ANTI_ALIAS_FLAG).apply{this.color=color;style=Paint.Style.FILL}
        }
        override fun draw(canvas:Canvas,mapView:MapView,shadow:Boolean){
            if(shadow)return
            val projection=mapView.projection
            points.forEach{p->
                val px=projection.toPixels(GeoPoint(p.lat,p.lon),null)
                canvas.drawCircle(px.x.toFloat(),px.y.toFloat(),5f,paintFor(p.type))
                canvas.drawCircle(px.x.toFloat(),px.y.toFloat(),5f,edge)
            }
        }
    }
}
