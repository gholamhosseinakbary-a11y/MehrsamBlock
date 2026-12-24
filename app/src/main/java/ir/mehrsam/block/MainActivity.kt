package ir.mehrsam.block

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.FileOutputStream
import java.text.DecimalFormat

class Store(context: Context) : SQLiteOpenHelper(context, "mehrsam.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE entries(id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT, title TEXT, qty REAL, amount REAL, hours REAL, date TEXT)")
        db.execSQL("CREATE TABLE settings(k TEXT PRIMARY KEY, v TEXT)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
    fun add(kind:String, title:String, qty:Double=0.0, amount:Double=0.0, hours:Double=0.0) {
        val v=ContentValues().apply {
            put("kind",kind); put("title",title); put("qty",qty); put("amount",amount); put("hours",hours)
            put("date", java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date()))
        }
        writableDatabase.insert("entries",null,v)
    }
    fun rows(): List<Row> {
        val out= mutableListOf<Row>()
        readableDatabase.rawQuery("SELECT id,kind,title,qty,amount,hours,date FROM entries ORDER BY id DESC",null).use { c ->
            while(c.moveToNext()) out += Row(c.getLong(0),c.getString(1),c.getString(2),c.getDouble(3),c.getDouble(4),c.getDouble(5),c.getString(6))
        }
        return out
    }
    fun delete(id:Long) { writableDatabase.delete("entries","id=?", arrayOf(id.toString())) }
}
data class Row(val id:Long,val kind:String,val title:String,val qty:Double,val amount:Double,val hours:Double,val date:String)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { MehrsamApp() } }
    }
}

@Composable
fun MehrsamApp() {
    val context= LocalContext.current
    val db= remember { Store(context) }
    var refresh by remember { mutableIntStateOf(0) }
    var tab by remember { mutableStateOf("داشبورد") }
    val rows= remember(refresh) { db.rows() }
    val produced=rows.filter{it.kind=="تولید"}.sumOf{it.qty}
    val sold=rows.filter{it.kind=="فروش"}.sumOf{it.qty}
    val materialCost=rows.filter{it.kind=="خرید متریال"}.sumOf{it.amount} - rows.filter{it.kind=="دریافت متریال"}.sumOf{it.amount}
    val laborCost=rows.filter{it.kind=="حقوق"}.sumOf{it.amount}
    val totalHours=rows.filter{it.kind=="ساعت کار"}.sumOf{it.hours}
    val totalCost=materialCost+laborCost
    val unitCost=if(produced>0) totalCost/produced else 0.0

    CompositionLocalProvider(LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Rtl) {
        Scaffold(topBar={ TopAppBarSimple() }) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).padding(14.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf("داشبورد","ثبت اطلاعات","گزارش‌ها").forEach { label ->
                        FilterChip(selected=tab==label,onClick={tab=label},label={Text(label)})
                    }
                }
                Spacer(Modifier.height(10.dp))
                when(tab) {
                    "داشبورد" -> Dashboard(produced,sold,materialCost,laborCost,totalHours,unitCost)
                    "ثبت اطلاعات" -> EntryScreen { kind,title,qty,amount,hours ->
                        db.add(kind,title,qty,amount,hours); refresh++
                        Toast.makeText(context,"اطلاعات ثبت شد",Toast.LENGTH_SHORT).show()
                    }
                    else -> Reports(rows) {
                        val csv=buildString {
                            append("نوع,عنوان,تعداد,مبلغ,ساعت,تاریخ\n")
                            rows.reversed().forEach { append("${it.kind},${it.title},${it.qty},${it.amount},${it.hours},${it.date}\n") }
                        }
                        val file=File(context.getExternalFilesDir(null),"mehrsam-report.csv")
                        file.writeText("\uFEFF"+csv, Charsets.UTF_8)
                        Toast.makeText(context,"فایل اکسل‌خوان ساخته شد: ${file.absolutePath}",Toast.LENGTH_LONG).show()
                    } onPdf@{
                        val doc=PdfDocument()
                        val page=doc.startPage(PdfDocument.PageInfo.Builder(595,842,1).create())
                        val p=Paint().apply{textSize=14f}
                        var y=50f
                        page.canvas.drawText("Mehrsam Block - Report",40f,y,p); y+=30
                        rows.take(35).forEach { r ->
                            page.canvas.drawText("${r.date} | ${r.kind} | ${r.title} | qty:${r.qty} | amount:${r.amount}",40f,y,p); y+=20
                        }
                        doc.finishPage(page)
                        val file=File(context.getExternalFilesDir(null),"mehrsam-report.pdf")
                        FileOutputStream(file).use{doc.writeTo(it)}; doc.close()
                        Toast.makeText(context,"PDF ذخیره شد: ${file.absolutePath}",Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun TopAppBarSimple() {
    CenterAlignedTopAppBar(title={Text("مهرسام بلوک", fontWeight=FontWeight.Bold)})
}

@Composable fun Dashboard(produced:Double,sold:Double,mat:Double,labor:Double,hours:Double,unit:Double) {
    Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
        Text("خلاصه عملکرد",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
        Metric("تعداد تولید شده",fmt(produced))
        Metric("تعداد فروخته شده",fmt(sold))
        Metric("موجودی تقریبی",fmt(produced-sold))
        Metric("هزینه خالص متریال",money(mat))
        Metric("حقوق ثبت‌شده",money(labor))
        Metric("ساعت کاری ثبت‌شده",fmt(hours))
        Metric("بهای تمام‌شده تقریبی هر بلوک",money(unit))
        Text("فرمول فعلی: (هزینه خالص متریال + حقوق ثبت‌شده) ÷ تعداد تولید. برای دقت بیشتر، ساعت کار و نرخ دستمزد ساعتی را در بخش ثبت اطلاعات وارد کنید.",style=MaterialTheme.typography.bodySmall)
    }
}
@Composable fun Metric(label:String,value:String) {
    Card(Modifier.fillMaxWidth()) { Row(Modifier.padding(14.dp),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) { Text(label); Text(value,fontWeight=FontWeight.Bold) } }
}
fun fmt(v:Double)=DecimalFormat("#,##0.##").format(v)
fun money(v:Double)=fmt(v)+" واحد پول"

@Composable
fun EntryScreen(onSave:(String,String,Double,Double,Double)->Unit) {
    var kind by remember { mutableStateOf("تولید") }
    var title by remember { mutableStateOf("") }
    var qty by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var hours by remember { mutableStateOf("") }
    val types=listOf("تولید","فروش","خرید متریال","دریافت متریال","پرداخت متریال","دریافت وجه","پرداخت وجه","حقوق","مساعده","دریافت چک","وصول چک","پرداخت با چک","ساعت کار")
    Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(9.dp)) {
        Text("ثبت عملیات",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
        var expanded by remember { mutableStateOf(false) }
        ExposedDropdownMenuBox(expanded=expanded,onExpandedChange={expanded=!expanded}) {
            OutlinedTextField(value=kind,onValueChange={},readOnly=true,label={Text("نوع عملیات")},modifier=Modifier.menuAnchor().fillMaxWidth())
            ExposedDropdownMenu(expanded=expanded,onDismissRequest={expanded=false}) {
                types.forEach { DropdownMenuItem(text={Text(it)},onClick={kind=it;expanded=false}) }
            }
        }
        OutlinedTextField(title,{title=it},label={Text("شرح / نام متریال / نام پرسنل / طرف حساب")},modifier=Modifier.fillMaxWidth())
        OutlinedTextField(qty,{qty=it},label={Text("تعداد (تولید یا فروش)")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),modifier=Modifier.fillMaxWidth())
        OutlinedTextField(amount,{amount=it},label={Text("مبلغ (ریال یا تومان؛ مطابق واحد انتخابی شما)")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),modifier=Modifier.fillMaxWidth())
        OutlinedTextField(hours,{hours=it},label={Text("ساعت کار")},keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Decimal),modifier=Modifier.fillMaxWidth())
        Button(onClick={
            if(title.isNotBlank()) {
                onSave(kind,title,qty.toDoubleOrNull()?:0.0,amount.toDoubleOrNull()?:0.0,hours.toDoubleOrNull()?:0.0)
                title="";qty="";amount="";hours=""
            }
        },modifier=Modifier.fillMaxWidth()) { Text("ذخیره اطلاعات") }
        Text("برای حقوق ساعتی، ابتدا «ساعت کار» و سپس «حقوق» را جداگانه ثبت کنید. شرح هر ثبت می‌تواند نام شخص، متریال یا شماره چک باشد.",style=MaterialTheme.typography.bodySmall)
    }
}

@Composable
fun Reports(rows:List<Row>,onCsv:()->Unit,onPdf:()->Unit) {
    Column(Modifier.fillMaxSize()) {
        Text("گزارش و خروجی",style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Button(onClick=onCsv,modifier=Modifier.fillMaxWidth()) { Text("خروجی CSV (قابل باز شدن در Excel)") }
        Button(onClick=onPdf,modifier=Modifier.fillMaxWidth()) { Text("ساخت فایل PDF") }
        Spacer(Modifier.height(8.dp))
        Text("آخرین ثبت‌ها",fontWeight=FontWeight.Bold)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(6.dp)) {
            rows.forEach { r ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp)) {
                        Text("${r.kind} — ${r.title}",fontWeight=FontWeight.Bold)
                        Text("تعداد: ${fmt(r.qty)} | مبلغ: ${money(r.amount)} | ساعت: ${fmt(r.hours)}")
                        Text(r.date,style=MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
