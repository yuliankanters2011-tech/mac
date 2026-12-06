package nl.tentfinder.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.content.Context;
import android.content.Intent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Vibrator;
import android.os.VibrationEffect;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.DateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;

public class MainActivity extends Activity {
    private static final int REQ_PERMS = 71;
    private final int bg = Color.rgb(13, 18, 36), panel = Color.rgb(25, 32, 57), muted = Color.rgb(161, 172, 197), accent = Color.rgb(126, 107, 255), mint = Color.rgb(83, 226, 190);
    private BluetoothLeScanner scanner;
    private BluetoothAdapter adapter;
    private boolean scanning = false;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, Beacon> beacons = new LinkedHashMap<>();
    private SharedPreferences prefs;
    private LinearLayout root, list;
    private TextView scanButton, selectedTitle, signalValue, signalLabel, lastSeen, locText, hint, filterButton, alertButton, statsText, scanDurationButton;
    private EditText searchBox;
    private Radar radar;
    private SignalGraph signalGraph;
    private final ArrayList<Integer> rssiHistory=new ArrayList<>();
    private String targetAddress = "", targetName = "", targetAlias = "", savedLocation = "";
    private String searchQuery = "";
    private int targetRssi = -100, scanSeconds = 60;
    private long targetSeenAt = 0, lastAlertAt = 0;
    private boolean likelyOnly = false, nearAlert = false;

    private static class Beacon { String address, name; int rssi, hits; long seen; Beacon(String a,String n,int r){address=a;name=n;rssi=r;hits=1;seen=System.currentTimeMillis();} }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(bg); getWindow().setNavigationBarColor(bg);
        if (Build.VERSION.SDK_INT >= 23) getWindow().getDecorView().setSystemUiVisibility(0);
        prefs = getSharedPreferences("tentfinder", MODE_PRIVATE);
        targetAddress = prefs.getString("target", ""); targetName = prefs.getString("name", ""); targetAlias = prefs.getString("alias", ""); savedLocation = prefs.getString("location", "");
        nearAlert = prefs.getBoolean("nearAlert", false); likelyOnly = prefs.getBoolean("likelyOnly", false); scanSeconds = prefs.getInt("scanSeconds", 60);
        BluetoothManager manager = (BluetoothManager)getSystemService(Context.BLUETOOTH_SERVICE); adapter = manager == null ? null : manager.getAdapter(); scanner = null;
        buildUi(); renderTarget();
        if (adapter == null || !getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) { toast("Dit toestel ondersteunt geen Bluetooth LE."); return; }
        requestPermissionsIfNeeded();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true); scroll.setBackgroundColor(bg);
        root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setPadding(dp(22), dp(18), dp(22), dp(28)); scroll.addView(root); setContentView(scroll);
        TextView brand = text("TENT FINDER", 12, mint, true); brand.setLetterSpacing(.16f); root.addView(brand);
        TextView title = text("Vind je\ntafelbordje", 32, Color.WHITE, true); title.setPadding(0,dp(7),0,dp(8)); root.addView(title);
        TextView sub = text("Bluetooth dichtbij zoeken · RadBeacon RBT-008", 13, muted, false); root.addView(sub);

        LinearLayout hero = card(); hero.setOrientation(LinearLayout.VERTICAL); LinearLayout.LayoutParams hp = params(-1,-2); hp.topMargin=dp(22); root.addView(hero,hp);
        radar = new Radar(this); LinearLayout.LayoutParams rp = params(-1,dp(176)); hero.addView(radar,rp);
        selectedTitle = text("Nog geen bordje gekozen", 16, Color.WHITE, true); selectedTitle.setGravity(Gravity.CENTER); hero.addView(selectedTitle,params(-1,-2));
        signalValue = text("— dBm", 27, mint, true); signalValue.setGravity(Gravity.CENTER); signalValue.setPadding(0,dp(6),0,0); hero.addView(signalValue,params(-1,-2));
        signalLabel = text("Start een scan om een beacon te zoeken", 12, muted, false); signalLabel.setGravity(Gravity.CENTER); signalLabel.setPadding(0,dp(3),0,dp(10)); hero.addView(signalLabel,params(-1,-2));
        TextView trendTitle=text("SIGNAALVERLOOP",10,muted,true);trendTitle.setLetterSpacing(.1f);trendTitle.setGravity(Gravity.CENTER);hero.addView(trendTitle,params(-1,-2));signalGraph=new SignalGraph(this);hero.addView(signalGraph,params(-1,dp(52)));
        scanButton = button("⌕   Start zoeken"); scanButton.setOnClickListener(v -> toggleScan()); hero.addView(scanButton,params(-1,dp(52)));
        LinearLayout scanTools=new LinearLayout(this); scanTools.setOrientation(LinearLayout.HORIZONTAL); LinearLayout.LayoutParams stp=params(-1,dp(44));stp.topMargin=dp(9);hero.addView(scanTools,stp);
        filterButton=button("Alles tonen");filterButton.setTextSize(12);filterButton.setOnClickListener(v->{likelyOnly=!likelyOnly;prefs.edit().putBoolean("likelyOnly",likelyOnly).apply();updateFilterLabel();updateList();});
        scanTools.addView(filterButton,new LinearLayout.LayoutParams(0,-1,1));
        scanDurationButton=button("Scan: "+scanSeconds+" sec");scanDurationButton.setTextSize(12);scanDurationButton.setOnClickListener(v->chooseScanDuration());LinearLayout.LayoutParams dtp=new LinearLayout.LayoutParams(0,-1,1);dtp.leftMargin=dp(8);scanTools.addView(scanDurationButton,dtp);
        alertButton=button("Nabijheidsalarm: "+(nearAlert?"AAN":"UIT"));alertButton.setTextSize(12);LinearLayout.LayoutParams alp=params(-1,dp(42));alp.topMargin=dp(8);hero.addView(alertButton,alp);alertButton.setOnClickListener(v->toggleNearAlert());

        TextView nearHead = text("LAATST GEZIEN",11,muted,true); nearHead.setLetterSpacing(.12f); nearHead.setPadding(0,dp(25),0,dp(9)); root.addView(nearHead);
        LinearLayout locCard=card(); locCard.setOrientation(LinearLayout.VERTICAL); root.addView(locCard,params(-1,-2));
        lastSeen=text("Nog niet waargenomen",15,Color.WHITE,true); locCard.addView(lastSeen,params(-1,-2));
        locText=text("Locatie wordt alleen op deze telefoon bewaard",12,muted,false); locText.setPadding(0,dp(7),0,0); locCard.addView(locText,params(-1,-2));
        LinearLayout locationActions=new LinearLayout(this);LinearLayout.LayoutParams lap=params(-1,dp(40));lap.topMargin=dp(12);locCard.addView(locationActions,lap);
        TextView mapButton=button("Open kaart");mapButton.setTextSize(12);mapButton.setOnClickListener(v->openSavedMap());locationActions.addView(mapButton,new LinearLayout.LayoutParams(0,-1,1));
        TextView clearLocation=button("Wis locatie");clearLocation.setTextSize(12);LinearLayout.LayoutParams clp=new LinearLayout.LayoutParams(0,-1,1);clp.leftMargin=dp(8);locationActions.addView(clearLocation,clp);clearLocation.setOnClickListener(v->clearSavedLocation());

        LinearLayout selectedActions=new LinearLayout(this);selectedActions.setOrientation(LinearLayout.HORIZONTAL);selectedActions.setPadding(0,dp(14),0,dp(2));root.addView(selectedActions,params(-1,dp(42)));
        TextView renameButton=button("Naam aanpassen");renameButton.setTextSize(12);renameButton.setOnClickListener(v->renameBeacon());selectedActions.addView(renameButton,new LinearLayout.LayoutParams(0,-1,1));
        TextView shareButton=button("Deel / kopieer");shareButton.setTextSize(12);LinearLayout.LayoutParams shp=new LinearLayout.LayoutParams(0,-1,1);shp.leftMargin=dp(8);selectedActions.addView(shareButton,shp);shareButton.setOnClickListener(v->shareBeacon());
        TextView forgetButton=button("Vergeet");forgetButton.setTextSize(12);LinearLayout.LayoutParams fgp=new LinearLayout.LayoutParams(0,-1,1);fgp.leftMargin=dp(8);selectedActions.addView(forgetButton,fgp);forgetButton.setOnClickListener(v->forgetBeacon());

        LinearLayout row = new LinearLayout(this); row.setGravity(Gravity.CENTER_VERTICAL); row.setPadding(0,dp(22),0,dp(8)); root.addView(row);
        TextView devicesTitle=text("BEACONS IN DE BUURT",11,muted,true); devicesTitle.setLetterSpacing(.12f); row.addView(devicesTitle,new LinearLayout.LayoutParams(0,-2,1));
        hint=text("Tik om te kiezen",11,muted,false); row.addView(hint);
        searchBox=new EditText(this);searchBox.setSingleLine(true);searchBox.setTextSize(14);searchBox.setTextColor(Color.WHITE);searchBox.setHintTextColor(muted);searchBox.setHint("Zoek naam of Bluetooth-adres");searchBox.setPadding(dp(14),0,dp(14),0);GradientDrawable sbg=new GradientDrawable();sbg.setColor(panel);sbg.setCornerRadius(dp(14));searchBox.setBackground(sbg);root.addView(searchBox,params(-1,dp(48)));
        searchBox.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int st,int c,int a){}public void onTextChanged(CharSequence s,int st,int before,int count){searchQuery=s.toString().toLowerCase(Locale.ROOT);updateList();}public void afterTextChanged(android.text.Editable e){}});
        statsText=text("Scansessies zijn lokaal; apparaten verdwijnen uit de lijst als ze niet meer worden gezien.",11,muted,false);statsText.setPadding(dp(3),dp(8),0,dp(6));root.addView(statsText,params(-1,-2));
        list=new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL); root.addView(list,params(-1,-2));
        TextView helpButton=button("Tips, RSSI en privacy");helpButton.setTextSize(13);LinearLayout.LayoutParams hbp=params(-1,dp(42));hbp.topMargin=dp(8);root.addView(helpButton,hbp);helpButton.setOnClickListener(v->showHelp());
        TextView note=text("Info: dit bordje heeft geen GPS. De app gebruikt Bluetooth-signaalsterkte voor nabijheid en kan optioneel de locatie van je telefoon opslaan wanneer het signaal wordt gezien. Scannen werkt zolang de app open is.",12,muted,false); note.setPadding(dp(2),dp(17),dp(2),0); root.addView(note);
    }

    private void requestPermissionsIfNeeded() {
        if (Build.VERSION.SDK_INT >= 23) {
            java.util.ArrayList<String> req=new java.util.ArrayList<>();
            if (Build.VERSION.SDK_INT >= 31) { if(checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)!=PackageManager.PERMISSION_GRANTED)req.add(Manifest.permission.BLUETOOTH_SCAN); if(checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED)req.add(Manifest.permission.BLUETOOTH_CONNECT); }
            else if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED)req.add(Manifest.permission.ACCESS_FINE_LOCATION);
            if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED)req.add(Manifest.permission.ACCESS_FINE_LOCATION);
            if(checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED)req.add(Manifest.permission.ACCESS_COARSE_LOCATION);
            if(!req.isEmpty())requestPermissions(req.toArray(new String[0]),REQ_PERMS);
        }
    }

    private void toggleScan() { if(scanning) stopScan(); else startScan(); }
    private long lastLocationRequest = 0;
    private void chooseScanDuration(){final int[] values={30,60,120,300};String[] labels={"30 seconden","1 minuut","2 minuten","5 minuten"};int pick=1;for(int i=0;i<values.length;i++)if(values[i]==scanSeconds)pick=i;new AlertDialog.Builder(this).setTitle("Scanduur").setSingleChoiceItems(labels,pick,(d,which)->{scanSeconds=values[which];prefs.edit().putInt("scanSeconds",scanSeconds).apply();scanDurationButton.setText("Scan: "+scanSeconds+" sec");d.dismiss();toast("Duur aangepast voor de volgende scan.");}).setNegativeButton("Annuleren",null).show();}
    private void updateFilterLabel(){if(filterButton!=null)filterButton.setText(likelyOnly?"Filter: RNTENT":"Alles tonen");}
    private void toggleNearAlert(){nearAlert=!nearAlert;prefs.edit().putBoolean("nearAlert",nearAlert).apply();alertButton.setText("Nabijheidsalarm: "+(nearAlert?"AAN":"UIT"));toast(nearAlert?"Trilalarm actief bij sterk signaal.":"Trilalarm uit.");}
    private void vibrateNear(){if(!nearAlert||System.currentTimeMillis()-lastAlertAt<15000)return;try{Vibrator vib=(Vibrator)getSystemService(VIBRATOR_SERVICE);if(vib!=null&&vib.hasVibrator()){if(Build.VERSION.SDK_INT>=26)vib.vibrate(VibrationEffect.createOneShot(180,VibrationEffect.DEFAULT_AMPLITUDE));else vib.vibrate(180);lastAlertAt=System.currentTimeMillis();}}catch(Exception ignored){}}
    private void openSavedMap(){if(!prefs.contains("lat")||!prefs.contains("lon")){toast("Er is nog geen locatie opgeslagen.");return;}double lat=Double.parseDouble(prefs.getString("lat","0")),lon=Double.parseDouble(prefs.getString("lon","0"));Uri uri=Uri.parse("geo:"+lat+","+lon+"?q="+lat+","+lon+"(Laatst gezien)");try{startActivity(new Intent(Intent.ACTION_VIEW,uri));}catch(Exception e){toast("Geen kaart-app gevonden.");}}
    private void clearSavedLocation(){savedLocation="";prefs.edit().remove("location").remove("lat").remove("lon").apply();lastSeen.setText("Nog niet waargenomen");locText.setText("Opgeslagen telefoonlocatie gewist");toast("Locatie van deze telefoon gewist.");}
    private void renameBeacon(){if(targetAddress.isEmpty()){toast("Kies eerst een beacon uit de lijst.");return;}EditText input=new EditText(this);input.setSingleLine(true);input.setText(targetAlias.isEmpty()?targetName:targetAlias);input.setSelection(input.length());new AlertDialog.Builder(this).setTitle("Eigen naam voor dit bordje").setMessage("Alleen lokaal op deze telefoon.").setView(input).setNegativeButton("Annuleren",null).setPositiveButton("Bewaar",(d,w)->{targetAlias=input.getText().toString().trim();prefs.edit().putString("alias_"+targetAddress,targetAlias).putString("alias",targetAlias).apply();renderTarget();}).show();}
    private void shareBeacon(){if(targetAddress.isEmpty()){toast("Kies eerst een beacon.");return;}String info="Tent Finder\n"+(targetAlias.isEmpty()?targetName:targetAlias)+"\nAdres: "+targetAddress+"\nSignaal: "+(targetRssi<=-100?"niet live":targetRssi+" dBm")+"\n"+(savedLocation.isEmpty()?"Geen telefoonlocatie opgeslagen.":"Laatst opgeslagen telefoonlocatie: "+savedLocation)+"\nLet op: locatie is van de telefoon, niet van de beacon.";Intent send=new Intent(Intent.ACTION_SEND);send.setType("text/plain");send.putExtra(Intent.EXTRA_TEXT,info);startActivity(Intent.createChooser(send,"Deel beaconinformatie"));}
    private void forgetBeacon(){if(targetAddress.isEmpty()){toast("Er is geen beacon gekozen.");return;}new AlertDialog.Builder(this).setTitle("Beacon vergeten?").setMessage("De selectie en eigen naam worden verwijderd. De opgeslagen locatie blijft staan.").setNegativeButton("Annuleren",null).setPositiveButton("Vergeet",(d,w)->{prefs.edit().remove("target").remove("name").remove("alias").remove("alias_"+targetAddress).apply();targetAddress="";targetName="";targetAlias="";targetRssi=-100;targetSeenAt=0;renderTarget();toast("Beacon niet meer geselecteerd.");}).show();}
    private void showHelp(){new AlertDialog.Builder(this).setTitle("Tips en privacy").setMessage("• Zoek naar RNTENT of RadBeacon, maar kies het juiste apparaat handmatig.\n• Tik op ‘Filter: RNTENT’ om de lijst te beperken; ‘Alles tonen’ laat alle BLE-apparaten zien.\n• dBm is geen exacte afstand: dichter bij nul betekent meestal sterker. De grafiek toont de laatste metingen; muren en telefoons beïnvloeden het signaal.\n• Kies een scanvenster van 30 sec tot 5 min. De lijst is gerangschikt op sterkste signaal; zoek op naam/adres of filter op mogelijke RNTENT/RadBeacon-namen.\n• Je kunt een eigen naam instellen, de beaconinformatie delen of de selectie vergeten.\n• Het alarm trilt maximaal eens per 15 seconden wanneer de gekozen beacon sterk binnenkomt.\n• ‘Open kaart’ toont de laatst opgeslagen telefoonpositie in een kaart-app. Dat is niet de positie van het bordje.\n• Alles blijft op je telefoon; er is geen account of cloud. Houd de app open tijdens zoeken.").setPositiveButton("Begrepen",null).show();}
    private void startScan() {
        if(adapter==null){toast("Bluetooth niet beschikbaar.");return;}
        if(Build.VERSION.SDK_INT>=31 && (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)!=PackageManager.PERMISSION_GRANTED || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED)){requestPermissionsIfNeeded();toast("Geef Bluetooth-toestemming om te zoeken.");return;}
        try { if(!adapter.isEnabled()){ toast("Zet Bluetooth aan en probeer opnieuw."); return; } } catch(SecurityException e){requestPermissionsIfNeeded();toast("Bluetooth-toestemming ontbreekt.");return;}
        if(Build.VERSION.SDK_INT>=31 && checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)!=PackageManager.PERMISSION_GRANTED){requestPermissionsIfNeeded();toast("Geef Bluetooth-toestemming om te zoeken.");return;}
        if(Build.VERSION.SDK_INT<31 && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED){requestPermissionsIfNeeded();toast("Geef locatietoestemming voor Bluetooth-scan.");return;}
        scanner=adapter.getBluetoothLeScanner(); if(scanner==null){toast("Bluetooth-scanner niet beschikbaar.");return;}
        beacons.clear();targetSeenAt=0;targetRssi=-100;updateList();
        try { scanner.startScan(callback); scanning=true; scanButton.setText("■   Stop zoeken"); signalLabel.setText("Zoeken naar BLE-beacons…"); handler.postDelayed(() -> { if(scanning) stopScan(); },scanSeconds*1000L); } catch(SecurityException e){toast("Bluetooth-toestemming ontbreekt.");}
    }
    private void stopScan(){try{if(scanner!=null)scanner.stopScan(callback);}catch(Exception ignored){} scanning=false; if(scanButton!=null)scanButton.setText("⌕   Start zoeken"); if(signalLabel!=null && targetAddress.isEmpty())signalLabel.setText("Scan gestopt · kies een beacon uit de lijst");}

    private final ScanCallback callback=new ScanCallback(){
        @Override public void onScanResult(int type, ScanResult result){
            String addr=result.getDevice().getAddress(); String name=result.getScanRecord()!=null?result.getScanRecord().getDeviceName():null;
            if(name==null||name.trim().isEmpty())try{name=result.getDevice().getName();}catch(SecurityException ignored){}
            if(name==null||name.trim().isEmpty())name="Onbekende BLE-beacon";
            final Beacon b=new Beacon(addr,name,result.getRssi());Beacon old=beacons.get(addr);if(old!=null)b.hits=old.hits+1;
            runOnUiThread(()->{long now=System.currentTimeMillis();beacons.put(addr,b);for(String key:new ArrayList<>(beacons.keySet())){Beacon item=beacons.get(key);if(item!=null&&now-item.seen>45000)beacons.remove(key);}updateList();if(addr.equals(targetAddress)){targetSeenAt=now;targetRssi=targetRssi<=-100?b.rssi:(int)(targetRssi*.65f+b.rssi*.35f);rssiHistory.add(targetRssi);if(rssiHistory.size()>30)rssiHistory.remove(0);if(signalGraph!=null)signalGraph.invalidate();renderTarget();vibrateNear();if(now-lastLocationRequest>60000){lastLocationRequest=now;savePhoneLocation();}}});
        }
        @Override public void onScanFailed(int error){runOnUiThread(()->{stopScan();toast("Bluetooth-scan mislukt ("+error+").");});}
    };

    private void updateList(){if(list==null)return;list.removeAllViews();ArrayList<Beacon> visible=new ArrayList<>();for(Beacon b:beacons.values()){String hay=(b.name+" "+b.address).toLowerCase(Locale.ROOT);boolean likely=b.name.toLowerCase(Locale.ROOT).contains("rntent")||b.name.toLowerCase(Locale.ROOT).contains("radbeacon")||b.name.toLowerCase(Locale.ROOT).contains("rbt");if((!likelyOnly||likely)&&(searchQuery.isEmpty()||hay.contains(searchQuery)))visible.add(b);}Collections.sort(visible,(a,b)->Integer.compare(b.rssi,a.rssi));if(hint!=null)hint.setText(visible.size()+" gevonden");if(statsText!=null)statsText.setText(beacons.size()+" actief · gesorteerd op sterkste signaal · apparaten vervallen na 45 sec");if(visible.isEmpty()){TextView empty=text(beacons.isEmpty()?(scanning?"Nog geen apparaten gevonden…":"Start een scan om apparaten te zien"):"Geen resultaten. Pas je zoektekst of filter aan.",13,muted,false);empty.setPadding(dp(4),dp(14),0,dp(14));list.addView(empty);return;}
        int shown=0;for(Beacon b:visible){if(shown++>=30)break;LinearLayout item=card();item.setOrientation(LinearLayout.HORIZONTAL);item.setGravity(Gravity.CENTER_VERTICAL);item.setPadding(dp(14),dp(12),dp(14),dp(12));LinearLayout.LayoutParams ip=params(-1,-2);ip.bottomMargin=dp(8);list.addView(item,ip);LinearLayout col=new LinearLayout(this);col.setOrientation(LinearLayout.VERTICAL);item.addView(col,new LinearLayout.LayoutParams(0,-2,1));String visibleName=b.address.equals(targetAddress)&&!targetAlias.isEmpty()?targetAlias:b.name;col.addView(text(visibleName,14,Color.WHITE,true),params(-1,-2));col.addView(text(b.address+"  ·  gezien "+b.hits+"×",11,muted,false),params(-1,-2));TextView r=text(b.rssi+" dBm",14,mint,true);item.addView(r);item.setOnClickListener(v->{targetAddress=b.address;targetName=b.name;targetAlias=prefs.getString("alias_"+targetAddress,"");targetRssi=b.rssi;targetSeenAt=b.seen;rssiHistory.clear();rssiHistory.add(b.rssi);if(signalGraph!=null)signalGraph.invalidate();prefs.edit().putString("target",targetAddress).putString("name",targetName).putString("alias",targetAlias).apply();renderTarget();toast("Beacon geselecteerd");});}}

    private void renderTarget(){if(selectedTitle==null)return;boolean has=!targetAddress.isEmpty();selectedTitle.setText(has?(targetAlias.isEmpty()?targetName:targetAlias):"Nog geen bordje gekozen");
        if(has){signalValue.setText(targetRssi<=-100?"— dBm":targetRssi+" dBm");String proximity=targetRssi>-55?"Heel dichtbij":targetRssi>-70?"Dichtbij":targetRssi>-85?"Verder weg":"Zwak signaal / buiten bereik";if(targetSeenAt>0&&System.currentTimeMillis()-targetSeenAt>8000)proximity="Niet meer gezien · "+proximity;signalLabel.setText(proximity+"  ·  "+shortAddress(targetAddress));radar.setStrength(targetRssi);}
        else {signalValue.setText("— dBm");signalLabel.setText("Start een scan om een beacon te zoeken");radar.setStrength(-100);}
        lastSeen.setText(savedLocation.isEmpty()?"Nog niet waargenomen":savedLocation);updateFilterLabel();
    }

    private void savePhoneLocation(){
        if(Build.VERSION.SDK_INT>=23 && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED){locText.setText("Locatie niet toegestaan · signaalsterkte is wel beschikbaar");return;}
        try { LocationManager lm=(LocationManager)getSystemService(LOCATION_SERVICE); Location best=null;
            for(String provider:lm.getProviders(true)){Location l=lm.getLastKnownLocation(provider);if(l!=null && System.currentTimeMillis()-l.getTime()<120000 && (best==null||l.getTime()>best.getTime()))best=l;}
            if(best!=null){saveLocation(best);}
            if(lm.isProviderEnabled(LocationManager.GPS_PROVIDER))lm.requestSingleUpdate(LocationManager.GPS_PROVIDER,new LocationListener(){@Override public void onLocationChanged(Location l){saveLocation(l);}},Looper.getMainLooper());
        }catch(Exception ignored){locText.setText("Geen telefoonlocatie beschikbaar; nabijheid blijft actief.");}
    }
    private void saveLocation(Location l){savedLocation=String.format(Locale.getDefault(),"%.5f, %.5f  ·  %s",l.getLatitude(),l.getLongitude(),DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(l.getTime())));prefs.edit().putString("location",savedLocation).putString("lat",Double.toString(l.getLatitude())).putString("lon",Double.toString(l.getLongitude())).apply();runOnUiThread(()->{lastSeen.setText(savedLocation);locText.setText("Telefoonpositie toen het bordje werd gezien · Open kaart om te bekijken");});}

    private LinearLayout card(){LinearLayout l=new LinearLayout(this);l.setPadding(dp(16),dp(15),dp(16),dp(15));GradientDrawable d=new GradientDrawable();d.setColor(panel);d.setCornerRadius(dp(20));l.setBackground(d);return l;}
    private TextView button(String s){TextView t=text(s,16,Color.WHITE,true);t.setGravity(Gravity.CENTER);GradientDrawable d=new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,new int[]{Color.rgb(111,94,255),Color.rgb(144,91,238)});d.setCornerRadius(dp(16));t.setBackground(d);t.setClickable(true);return t;}
    private TextView text(String s,int size,int color,boolean bold){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return t;}
    private LinearLayout.LayoutParams params(int w,int h){return new LinearLayout.LayoutParams(w<0?w:dp(w),h<0?h:dp(h));}
    private int dp(float x){return (int)(x*getResources().getDisplayMetrics().density+.5f);}
    private String shortAddress(String a){return a.length()>11?a.substring(0,11)+"…":a;}
    private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    @Override public void onRequestPermissionsResult(int req,String[] perms,int[] results){super.onRequestPermissionsResult(req,perms,results);if(req==REQ_PERMS){boolean bleOk=Build.VERSION.SDK_INT>=31?checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)==PackageManager.PERMISSION_GRANTED&&checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED:checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED;if(bleOk){boolean locationOk=checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED||checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED;toast(locationOk?"Toestemmingen ingesteld. Start zoeken wanneer je klaar bent.":"Bluetooth zoeken kan; locatie opslaan staat uit.");}else toast("Bluetooth-toestemming ontbreekt; de app kan niet zoeken.");}}
    @Override protected void onPause(){super.onPause();}

    private class SignalGraph extends View {
        private final android.graphics.Paint p=new android.graphics.Paint(3);
        SignalGraph(Context c){super(c);}
        @Override protected void onDraw(android.graphics.Canvas c){super.onDraw(c);float left=dp(12),right=getWidth()-dp(12),top=dp(5),bottom=getHeight()-dp(5);p.setStyle(android.graphics.Paint.Style.STROKE);p.setStrokeWidth(dp(1));p.setColor(Color.argb(45,170,183,220));for(int i=1;i<=2;i++){float y=top+(bottom-top)*i/3f;c.drawLine(left,y,right,y,p);}if(rssiHistory.size()<2){p.setColor(muted);p.setStrokeWidth(dp(1));c.drawLine(left,(top+bottom)/2,right,(top+bottom)/2,p);return;}p.setColor(mint);p.setStrokeWidth(dp(2));android.graphics.Path path=new android.graphics.Path();for(int i=0;i<rssiHistory.size();i++){float x=left+(right-left)*i/(Math.max(1,rssiHistory.size()-1));float val=Math.max(-100,Math.min(-40,rssiHistory.get(i)));float y=bottom-(val+100f)/60f*(bottom-top);if(i==0)path.moveTo(x,y);else path.lineTo(x,y);}c.drawPath(path,p);}
    }

    private class Radar extends View {
        private final android.graphics.Paint p=new android.graphics.Paint(3); private int strength=-100;
        Radar(Context c){super(c);setLayerType(View.LAYER_TYPE_SOFTWARE,null);}
        void setStrength(int s){strength=s;invalidate();}
        @Override protected void onDraw(android.graphics.Canvas c){super.onDraw(c);float cx=getWidth()/2f,cy=getHeight()/2f+dp(2);float max=Math.min(getWidth(),getHeight())*.39f;
            p.setStyle(android.graphics.Paint.Style.STROKE);p.setStrokeWidth(dp(1));for(int i=1;i<=3;i++){p.setColor(Color.argb(45,170,183,220));c.drawCircle(cx,cy,max*i/3,p);}p.setStyle(android.graphics.Paint.Style.FILL);
            float ratio=Math.max(.16f,Math.min(1f,(strength+100f)/65f));p.setColor(Color.argb(30,126,107,255));c.drawCircle(cx,cy,max*ratio,p);
            p.setColor(accent);p.setShadowLayer(dp(18),0,0,accent);c.drawCircle(cx,cy,dp(18),p);p.clearShadowLayer();p.setColor(Color.WHITE);c.drawCircle(cx,cy,dp(6),p);
            p.setColor(Color.argb(50,126,107,255));p.setStyle(android.graphics.Paint.Style.STROKE);p.setStrokeWidth(dp(2));c.drawCircle(cx,cy,max*ratio,p);p.setStyle(android.graphics.Paint.Style.FILL);
        }
    }
}
