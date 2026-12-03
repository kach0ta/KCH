package com.kach0ta.kch;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Base64;
import android.widget.ImageView;
import android.widget.FrameLayout;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.security.MessageDigest;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final String API = "https://kch-api.de2.netrun.io";
    private static final int BG=Color.rgb(9,11,20), PANEL=Color.rgb(25,29,48);
    private static final int FLAKE_COUNT=42;
    private static final float[] snowX=new float[FLAKE_COUNT], snowY=new float[FLAKE_COUNT], snowSpeed=new float[FLAKE_COUNT], snowRadius=new float[FLAKE_COUNT], snowDrift=new float[FLAKE_COUNT];
    private static final Random snowRandom=new Random(0x4B4348);
    private static boolean snowInitialized=false;
    private static int snowLastWidth=0,snowLastHeight=0;
    private static long snowLastFrameTime=0;
    private static final int PANEL2=Color.rgb(34,39,64), PURPLE=Color.rgb(169,126,255);
    private static final int ACID=Color.rgb(194,255,92), CYAN=Color.rgb(130,211,255);
    private static final int WHITE=Color.rgb(245,246,255), MUTED=Color.rgb(166,174,198);
    private static final String TOKEN_AAD="kch.session.token.v1";
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private LinearLayout root, content;
    private EditText username,password;
    private TextView status;
    private JSONArray cachedChats=new JSONArray();
    private boolean chatsLoaded=false, chatsLoading=false;
    private final Set<String> selectedChats=new HashSet<>();
    private boolean chatSelectionMode=false;
    private LinearLayout chatSelectionBar;
    private TextView chatSelectionCount;
    private String selectedTab="chats";
    private final Set<String> selectedMessageIds=new HashSet<>();
    private boolean messageSelectionMode=false;
    private LinearLayout conversationSelectionBar;
    private TextView conversationSelectionCount;
    private LinearLayout conversationMessageComposer;
    private static final int PICK_AVATAR=701;
    private static final int PICK_PLUGIN=702;
    private JSONObject myProfile=new JSONObject();
    private String currentScreen="auth";
    private String activeSelfConversationId="";
    private String activeConversationId="";
    private String activeConversationTitle="";
    private String activeConversationKind="";
    private LinearLayout selfMessageList;
    private ScrollView selfMessageScroll;
    private EditText selfMessageInput;
    private TextView selfChatStatus;
    private boolean selfMessagesLoading=false;
    private LinearLayout conversationMessageList;
    private EditText conversationMessageInput;
    private TextView conversationMessageStatus;
    private ScrollView conversationMessageScroll;
    private boolean conversationSending=false;
    private String conversationSendToken="";
    private ArrayList<String> queuedConversationChunks;
    private int queuedConversationChunkIndex=0;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        prefs=getSharedPreferences("kch_session",MODE_PRIVATE);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        getWindow().getDecorView().setSystemUiVisibility(0);
        String token=readEncryptedToken();
        if(token!=null) loadChats(); else showAuth();
    }

    @Override public void onBackPressed() {
        if("account".equals(currentScreen)) {
            if(accountOpenedFromSettings) showSettings(); else renderHome();
            return;
        }
        if("settings".equals(currentScreen)) {
            if(settingsSubpage) showSettings(); else renderHome();
            return;
        }
        if("conversation".equals(currentScreen) && messageSelectionMode) { clearMessageSelection(); return; }
        if("self_chat".equals(currentScreen) || "conversation".equals(currentScreen)) {
            clearMessageSelectionState();
            activeConversationId="";
            activeSelfConversationId="";
            conversationMessageList=null;conversationMessageInput=null;
            conversationMessageStatus=null;conversationMessageScroll=null;
            conversationSending=false;
            conversationSendToken="";
            queuedConversationChunks=null;queuedConversationChunkIndex=0;
            renderHome();
            return;
        }
        if("home".equals(currentScreen) && !"chats".equals(selectedTab)) {
            selectedTab="chats";
            renderHome();
            return;
        }
        if("home".equals(currentScreen)) {
            super.onBackPressed();
            return;
        }
        super.onBackPressed();
    }

    private void base(String subtitle) {
        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        scroll.setClipToPadding(false);
        root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18),dp(22),dp(18),dp(22));
        scroll.addView(root);
        FrameLayout frame=new FrameLayout(this);
        frame.addView(scroll,new FrameLayout.LayoutParams(-1,-1));
        if(prefs.getBoolean("snow_enabled",true)) {
            SnowfallView snow=new SnowfallView(this);
            frame.addView(snow,new FrameLayout.LayoutParams(-1,-1));
        }
        setContentView(frame);
        frame.setAlpha(0f);
        frame.setTranslationY(dp(7));
        frame.animate().alpha(1f).translationY(0f).setDuration(190).start();
        TextView section=label(subtitle,10,ACID,true);
        section.setLetterSpacing(.12f);
        add(root,section,18);
    }

    private void showAuth() {
        currentScreen="auth";
        base("PRIVATE MESSENGER  /  ВХОД");
        LinearLayout panel=panel();
        add(root,panel,8);
        add(panel,label("Связь без лишнего шума.",23,WHITE,true),2);
        add(panel,label("Войди или создай аккаунт K.C.H.",13,MUTED,false),7);
        username=field("",false);
        add(panel,usernameField(username,"Юзернейм"),18);
        password=field("Пароль",true);
        add(panel,password,10);
        Button login=button("ВОЙТИ",PURPLE,WHITE);
        add(panel,login,16);
        Button register=button("СОЗДАТЬ АККАУНТ",ACID,BG);
        add(panel,register,9);
        status=label("",12,CYAN,false);
        add(panel,status,12);
        login.setOnClickListener(v->authenticate(false));
        register.setOnClickListener(v->authenticate(true));
        footer();
    }

    private void showRegistration() {
        currentScreen="auth";
        base("PRIVATE MESSENGER  /  РЕГИСТРАЦИЯ");
        LinearLayout panel=panel();
        add(root,panel,8);
        add(panel,label("Сессия больше не действует.",21,WHITE,true),2);
        add(panel,label("Войди в существующий аккаунт или создай новый K.C.H.",13,MUTED,false),7);
        username=field("",false);
        add(panel,usernameField(username,"Юзернейм"),18);
        password=field("Пароль",true);
        add(panel,password,10);
        Button register=button("СОЗДАТЬ АККАУНТ",ACID,BG);
        add(panel,register,16);
        Button login=button("УЖЕ ЕСТЬ АККАУНТ — ВОЙТИ",PURPLE,WHITE);
        add(panel,login,9);
        status=label("",12,CYAN,false);
        add(panel,status,12);
        register.setOnClickListener(v->authenticate(true));
        login.setOnClickListener(v->authenticate(false));
        footer();
    }

    private boolean isUnauthorized(Exception e) {
        String value=e==null||e.getMessage()==null?"":e.getMessage().toLowerCase(java.util.Locale.US);
        return value.contains("unauthorized")||value.contains("session_expired")||
                value.contains("token_expired")||
                value.contains("invalid_session");
    }

    private void handleSessionFailure(Exception e) {
        if(isUnauthorized(e)) {
            prefs.edit().remove("token_enc").remove("token").apply();
            showRegistration();
        } else {
            android.widget.Toast.makeText(this,message(e),android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private void authenticate(boolean create) {
        String name=normalizeUsername(username.getText().toString());
        String pass=password.getText().toString();
        String validation=validateCredentials(name,pass);
        if(validation!=null){showStatus(validation);return;}
        hideKeyboard();
        JSONObject body=new JSONObject();
        try{body.put("username",name);body.put("password",pass);}catch(Exception ignored){}
        showStatus("Подключаемся к серверу…");
        io.execute(()->{
            try{
                JSONObject result=request("POST",create?"/v1/auth/register":"/v1/auth/login",body,null);
                String token=result.getString("token");
                String encrypted=Aes256Gcm.encrypt(token,TOKEN_AAD.getBytes(StandardCharsets.UTF_8));
                prefs.edit().putString("token_enc",encrypted).remove("token").putString("username",name.toLowerCase()).apply();
                runOnUiThread(this::loadChats);
            }catch(Exception e){runOnUiThread(()->handleSessionFailure(e));}
        });
    }

    private String readEncryptedToken() {
        String encrypted=prefs.getString("token_enc",null);
        if(encrypted!=null){
            try{return Aes256Gcm.decrypt(encrypted,TOKEN_AAD.getBytes(StandardCharsets.UTF_8));}
            catch(Exception e){prefs.edit().remove("token_enc").remove("token").apply();return null;}
        }
        // One-time migration of the old plaintext session token.
        String legacy=prefs.getString("token",null);
        if(legacy==null)return null;
        try{
            String sealed=Aes256Gcm.encrypt(legacy,TOKEN_AAD.getBytes(StandardCharsets.UTF_8));
            prefs.edit().putString("token_enc",sealed).remove("token").apply();
            return legacy;
        }catch(GeneralSecurityException e){
            prefs.edit().remove("token").apply();
            return null;
        }
    }

    private String sessionToken() {
        try{
            String value=prefs.getString("token_enc",null);
            return value==null?null:Aes256Gcm.decrypt(value,TOKEN_AAD.getBytes(StandardCharsets.UTF_8));
        }catch(Exception e){return null;}
    }

    private String stableDeviceId() {
        String id=prefs.getString("device_id",null);
        if(id==null||id.isEmpty()){
            id=UUID.randomUUID().toString();
            prefs.edit().putString("device_id",id).apply();
        }
        return id;
    }

    private void registerDeviceBestEffort(String accountId,String token) {
        try {
            String deviceId=stableDeviceId();
            DeviceRegistrationProof proof=DeviceRegistrationProof.create(accountId,deviceId);
            JSONObject body=new JSONObject();
            body.put("deviceId",deviceId);
            body.put("identityPublicKey",Base64.encodeToString(proof.getIdentityPublicKey(),Base64.NO_WRAP));
            body.put("signature",Base64.encodeToString(proof.getSignature(),Base64.NO_WRAP));
            request("POST","/v1/devices/register",body,token);
            prefs.edit().putString("registered_device_account",accountId).apply();
            publishPrekeys(accountId,deviceId,token);
        } catch(Exception ignored) {
            // Login remains available while older server deployments are being upgraded.
            // Registration is retried at the next successful authentication.
        }
    }


    private void publishPrekeys(String accountId,String deviceId,String token) throws Exception {
        long nowSeconds=System.currentTimeMillis()/1000L;
        long bucket=(nowSeconds/(30L*24L*60L*60L))*(30L*24L*60L*60L);
        long expiresAt=bucket+60L*24L*60L*60L;
        String signedId="spk-"+bucket;
        LocalPreKeyStore.StoredPreKey signed=LocalPreKeyStore.getOrCreate(
                this,accountId,deviceId,signedId,expiresAt);
        List<LocalOneTimePreKeyStore.StoredOneTimePreKey> keys;
        int existing=LocalOneTimePreKeyStore.countForDevice(this,accountId,deviceId);
        while(existing<20) {
            LocalOneTimePreKeyStore.createNew(this,accountId,deviceId);
            existing=LocalOneTimePreKeyStore.countForDevice(this,accountId,deviceId);
        }
        keys=LocalOneTimePreKeyStore.listForPublication(this,accountId,deviceId);
        JSONObject signedJson=new JSONObject();
        signedJson.put("keyId",signed.bundle.keyId);
        signedJson.put("expiresAt",signed.bundle.expiresAtEpochSeconds);
        signedJson.put("publicKey",Base64.encodeToString(signed.bundle.getPublicKeyEncoded(),Base64.NO_WRAP));
        signedJson.put("signature",Base64.encodeToString(signed.bundle.getSignature(),Base64.NO_WRAP));
        JSONArray oneTimeJson=new JSONArray();
        for(LocalOneTimePreKeyStore.StoredOneTimePreKey key:keys) {
            JSONObject item=new JSONObject();
            item.put("keyId",key.keyId);
            item.put("publicKey",Base64.encodeToString(key.publicKeyEncoded,Base64.NO_WRAP));
            item.put("signature",Base64.encodeToString(key.signature,Base64.NO_WRAP));
            oneTimeJson.put(item);
        }
        JSONObject payload=new JSONObject();
        payload.put("signedPreKey",signedJson);
        payload.put("oneTimePreKeys",oneTimeJson);
        request("POST","/v1/devices/"+deviceId+"/prekeys",payload,token);
        for(LocalOneTimePreKeyStore.StoredOneTimePreKey key:keys) {
            if(LocalOneTimePreKeyStore.STATUS_LOCAL_ONLY.equals(key.status)) {
                LocalOneTimePreKeyStore.markPublished(this,key.keyId);
            }
        }
    }

    private boolean isServerSleeping(Exception e) {
        String m=e==null?"":String.valueOf(e.getMessage()).toLowerCase(java.util.Locale.US);
        return m.contains("server_sleeping")||m.contains("http 502")||
                m.contains("http 503")||m.contains("http 504")||
                m.contains("sockettimeoutexception")||m.contains("read timed out");
    }

    private void loadChats() {
        if(chatsLoaded && !chatsLoading) { renderHome(); return; }
        if(chatsLoading) return;
        chatsLoading=true;
        base("ТВОЁ ПРОСТРАНСТВО");
        add(root,label("Загружаем твои диалоги…",14,MUTED,false),14);
        io.execute(()->{
            try{
                String authToken=sessionToken();
                try {
                    JSONObject account=request("GET","/v1/me",null,authToken);
                    String accountId=account.optString("id","");
                    if(!accountId.isEmpty()) registerDeviceBestEffort(accountId,authToken);
                } catch(Exception accountError) {
                    if(isServerSleeping(accountError)) throw accountError;
                }
                JSONObject data=request("GET","/v1/conversations",null,authToken);
                JSONArray chats=data.optJSONArray("conversations");
                runOnUiThread(()->{cachedChats=chats==null?new JSONArray():chats;chatsLoaded=true;chatsLoading=false;renderHome();});
            }catch(Exception e){
                runOnUiThread(()->{
                    chatsLoading=false;
                    if(isUnauthorized(e)){prefs.edit().remove("token_enc").remove("token").apply();showRegistration();}
                    else{
                        boolean sleeping=isServerSleeping(e);
                        base(sleeping?"СЕРВЕР ПРОСЫПАЕТСЯ":"НЕТ СОЕДИНЕНИЯ");
                        LinearLayout panel=panel();add(root,panel,8);
                        add(panel,label(sleeping?"Сервер уснул. Подождите около 10 секунд и перейдите":"Не удалось загрузить чаты",19,WHITE,true),2);
                        add(panel,label(sleeping?"Первый запрос после простоя может разбудить сервер. Нажмите повторить примерно через 10 секунд.":message(e),13,MUTED,false),8);
                        Button retry=button("ПОВТОРИТЬ",PURPLE,WHITE);add(panel,retry,14);retry.setOnClickListener(v->loadChats());
                        footer();
                    }
                });
            }
        });
    }

    private boolean isEnglish() { return prefs != null && prefs.getBoolean("language_en", false); }
    private String tx(String ru, String en) { return isEnglish() ? en : ru; }

    private void renderHome() {
        currentScreen="home";
        base("K.C.H.  /  "+tx("СООБЩЕНИЯ","MESSAGES"));
        LinearLayout header=new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        add(root,header,4);
        LinearLayout heading=new LinearLayout(this);
        heading.setOrientation(LinearLayout.VERTICAL);
        header.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        heading.addView(label(tx("Сообщения","Messages"),25,WHITE,true));
        add(heading,label(tx("Твои разговоры и пространства","Your conversations and spaces"),11,MUTED,false),3);
        Button compose=button("+",PURPLE,WHITE);
        header.addView(compose,new LinearLayout.LayoutParams(dp(48),dp(48)));
        compose.setOnClickListener(v->showUserSearch());
        EditText search=field(tx("Поиск","Search"),false);
        search.setFocusable(false);
        search.setOnClickListener(v->showUserSearch());
        add(root,search,14);
        LinearLayout tabs=new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setPadding(dp(3),dp(3),dp(3),dp(3));
        tabs.setBackground(glass(0x6620243A,0x66292B49,24));
        add(root,tabs,10);
        addTab(tabs,tx("Чаты","Chats"),"chats");
        addTab(tabs,tx("Каналы","Channels"),"channels");
        content=new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        add(root,content,10);
        renderTabContent();
        LinearLayout bottom=new LinearLayout(this);
        bottom.setGravity(Gravity.CENTER);
        bottom.setPadding(dp(7),dp(7),dp(7),dp(7));
        bottom.setBackground(glass(0xDD242942,0xCC302B52,22));
        add(root,bottom,14);
        Button chats=button(tx("Чаты","Chats"),selectedTab.equals("chats")?0xAA69549A:PANEL2,selectedTab.equals("chats")?WHITE:MUTED);
        bottom.addView(chats,new LinearLayout.LayoutParams(0,dp(46),1));
        Button settings=button(tx("Настройки","Settings"),PANEL2,WHITE);
        LinearLayout.LayoutParams settingsParams=new LinearLayout.LayoutParams(0,dp(46),1);
        settingsParams.leftMargin=dp(7);bottom.addView(settings,settingsParams);
        chats.setOnClickListener(v->{selectedTab="chats";renderHome();});
        settings.setOnClickListener(v->showSettings());
        footer();
    }

    private void addTab(LinearLayout row,String title,String key) {
        Button b=button(title,selectedTab.equals(key)?0xAA69549A:Color.TRANSPARENT,selectedTab.equals(key)?WHITE:MUTED);
        b.setBackground(glass(selectedTab.equals(key)?0xAA69549A:0x0020243A,selectedTab.equals(key)?0xAA51447E:0x0020243A,22));
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,dp(42),1);
        p.setMargins(dp(2),0,dp(2),0);row.addView(b,p);
        b.setOnClickListener(v->{selectedTab=key;renderHome();});
    }

    private void renderTabContent() {
        content.removeAllViews();
        chatSelectionBar=null;chatSelectionCount=null;
        if("chats".equals(selectedTab)){
            if(chatSelectionMode) addSelectionToolbar();
            addRestoreHiddenChats();
            boolean hasSavedMessages=false;
            for(int i=0;i<cachedChats.length();i++){JSONObject saved=cachedChats.optJSONObject(i);if(saved!=null&&"Избранное".equals(saved.optString("title","")))hasSavedMessages=true;}
            if(!hasSavedMessages)addFavoritesChatCard();
            if(cachedChats.length()==0){
                emptyState(tx("Здесь появятся твои чаты","Your chats will appear here"),
                        tx("Начни с Избранного или создай новый диалог.","Start with Saved Messages or create a conversation."));
                return;
            }
            ArrayList<JSONObject> ordered=new ArrayList<>();
            for(int i=0;i<cachedChats.length();i++){JSONObject c=cachedChats.optJSONObject(i);if(c!=null)ordered.add(c);}
            Set<String> pinned=prefs.getStringSet("pinned_chats",new HashSet<>());
            Collections.sort(ordered,(a,b)->Boolean.compare(pinned.contains(b.optString("id")),pinned.contains(a.optString("id"))));
            Set<String> hidden=prefs.getStringSet("hidden_chats",new HashSet<>());
            boolean any=false;
            for(JSONObject c:ordered){
                if(hidden.contains(c.optString("id"))) continue;
                String kind=c.optString("kind","chat");
                String title=c.optString("title","");
                if(title==null||title.trim().isEmpty()||"null".equalsIgnoreCase(title.trim()))title=kind.equals("direct")?tx("Личный чат","Private chat"):kind.equals("group")?tx("Группа","Group"):tx("Приватный канал","Private channel");
                addChatCard(c.optString("id"),title,kind.equals("direct")?tx("ЛИЧНЫЙ ДИАЛОГ","DIRECT CHAT"):kind.equals("group")?tx("ГРУППА","GROUP"):tx("КАНАЛ","CHANNEL"),c.optString("role","member"));
                any=true;
            }
            if(!any) emptyState(tx("Список пока пуст","Nothing here yet"),tx("Скрытые чаты можно восстановить выше.","Hidden chats can be restored above."));
        }else{
            emptyState(tx("Каналы","Channels"),tx("Твои приватные каналы будут здесь.","Your private channels will appear here."));
        }
    }

    private void addFavoritesChatCard() {
        LinearLayout card=panel();
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams p=params();p.topMargin=dp(9);content.addView(card,p);
        TextView avatar=label("★",20,ACID,true);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(glass(0xCC604E91,0xCC32718B,50));
        card.addView(avatar,new LinearLayout.LayoutParams(dp(48),dp(48)));
        LinearLayout details=new LinearLayout(this);details.setOrientation(1);
        LinearLayout.LayoutParams detailsParams=new LinearLayout.LayoutParams(0,-2,1);
        detailsParams.leftMargin=dp(12);card.addView(details,detailsParams);
        details.addView(label("Избранное",15,WHITE,true));
        add(details,label("Личный чат · заметки и сообщения себе",10,MUTED,false),4);
        card.addView(label("›",22,CYAN,false));
        card.setOnClickListener(v->openSelfChat());
    }

    private void addChatCard(String id,String title,String kind,String role) {
        LinearLayout card=panel();
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams p=params();p.topMargin=0;content.addView(card,p);
        card.setPadding(dp(8),dp(8),dp(8),dp(8));card.setBackgroundColor(Color.TRANSPARENT);
        TextView avatar=label(initials(title),18,WHITE,true);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(glass(0xCC604E91,0xCC32718B,50));
        LinearLayout.LayoutParams ap=new LinearLayout.LayoutParams(dp(48),dp(48));
        card.addView(avatar,ap);
        LinearLayout details=new LinearLayout(this);details.setOrientation(1);
        LinearLayout.LayoutParams dp=new LinearLayout.LayoutParams(0,-2,1);
        dp.leftMargin=dp(12);card.addView(details,dp);
        details.addView(label(title,15,WHITE,true));
        add(details,label(kind+"  ·  "+role,10,MUTED,false),4);
        boolean pinned=prefs.getStringSet("pinned_chats",new HashSet<>()).contains(id);
        boolean selected=selectedChats.contains(id);
        TextView arrow=label(selected?"✓":(pinned?"⌖":"›"),selected?25:22,selected?ACID:CYAN,true);card.addView(arrow);
        if(selected) {
            GradientDrawable chosen=glass(0xFF485A82,0xFF514477,22);
            chosen.setStroke(dp(2),ACID);
            card.setBackground(chosen);
            card.setElevation(dp(5));
            avatar.setBackground(glass(0xFF7560B8,0xFF32718B,50));
        }
        card.setTag(id);
        card.setOnLongClickListener(v->{if(!chatSelectionMode){chatSelectionMode=true;selectedChats.clear();}toggleChatSelection(id);return true;});
        card.setOnClickListener(v->{if(chatSelectionMode)toggleChatSelection(id);else if("Избранное".equals(title))openSelfChat();else openConversation(id,title,kind);});
    }

    private void toggleChatSelection(String id) {
        if(selectedChats.contains(id))selectedChats.remove(id);else selectedChats.add(id);
        if(selectedChats.isEmpty()){
            chatSelectionMode=false;
            if(chatSelectionBar!=null&&chatSelectionBar.getParent()==content)content.removeView(chatSelectionBar);
            chatSelectionBar=null;chatSelectionCount=null;
        } else {
            chatSelectionMode=true;
            if(chatSelectionBar==null)addSelectionToolbar();
        }
        refreshChatSelectionStyles();
        if(chatSelectionCount!=null)chatSelectionCount.setText("Выбрано: "+selectedChats.size());
    }
    private void clearChatSelection(){
        selectedChats.clear();chatSelectionMode=false;
        if(chatSelectionBar!=null&&chatSelectionBar.getParent()==content)content.removeView(chatSelectionBar);
        chatSelectionBar=null;chatSelectionCount=null;
        refreshChatSelectionStyles();
    }
    private void refreshChatSelectionStyles(){
        if(content==null)return;
        Set<String> pinned=prefs.getStringSet("pinned_chats",new HashSet<>());
        for(int i=0;i<content.getChildCount();i++){
            View view=content.getChildAt(i);
            if(!(view instanceof LinearLayout))continue;
            LinearLayout card=(LinearLayout)view;
            Object tag=card.getTag();if(!(tag instanceof String))continue;
            String id=(String)tag;boolean selected=selectedChats.contains(id);
            card.setBackground(selected?glass(0xFF485A82,0xFF514477,22):null);
            card.setElevation(selected?dp(4):0);
            if(card.getChildCount()>0&&card.getChildAt(0) instanceof TextView){
                card.getChildAt(0).setBackground(glass(selected?0xFF7560B8:0xCC604E91,selected?0xFF32718B:0xCC32718B,50));
            }
            if(card.getChildCount()>2&&card.getChildAt(card.getChildCount()-1) instanceof TextView){
                TextView arrow=(TextView)card.getChildAt(card.getChildCount()-1);
                arrow.setText(selected?"✓":(pinned.contains(id)?"⌖":"›"));
                arrow.setTextColor(selected?ACID:CYAN);
            }
        }
    }
    private void addSelectionToolbar(){
        LinearLayout bar=panel();chatSelectionBar=bar;LinearLayout.LayoutParams barParams=params();barParams.topMargin=dp(6);content.addView(bar,0,barParams);
        chatSelectionCount=label("Выбрано: "+selectedChats.size(),13,ACID,true);add(bar,chatSelectionCount,2);
        LinearLayout actions=new LinearLayout(this);actions.setOrientation(0);add(bar,actions,8);
        Button pin=button("ЗАКРЕПИТЬ",PANEL2,WHITE);actions.addView(pin,new LinearLayout.LayoutParams(0,dp(44),1));
        Button remove=button("УДАЛИТЬ",0xFF6B344A,WHITE);LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(0,dp(44),1);rp.leftMargin=dp(6);actions.addView(remove,rp);
        Button cancel=button("ОТМЕНА",PANEL2,MUTED);add(bar,cancel,6);
        pin.setOnClickListener(v->{Set<String> saved=new HashSet<>(prefs.getStringSet("pinned_chats",new HashSet<>()));saved.addAll(selectedChats);prefs.edit().putStringSet("pinned_chats",saved).apply();clearChatSelection();});
        remove.setOnClickListener(v->new android.app.AlertDialog.Builder(this).setTitle("Удалить чаты?").setMessage("Чаты будут удалены из твоего списка на сервере. В группах остальные участники сохранят переписку. Если ты последний участник, сервер удалит чат и его сообщения полностью.").setNegativeButton("ОТМЕНА",(d,w)->{}).setPositiveButton("УДАЛИТЬ",(d,w)->deleteSelectedChats()).show());
        cancel.setOnClickListener(v->clearChatSelection());
    }

    private void addRestoreHiddenChats() {
        Set<String> hidden=new HashSet<>(prefs.getStringSet("hidden_chats",new HashSet<>()));
        Set<String> available=new HashSet<>();
        for(int i=0;i<cachedChats.length();i++){
            JSONObject chat=cachedChats.optJSONObject(i);
            if(chat!=null){String id=chat.optString("id","");if(!id.isEmpty()&&hidden.contains(id))available.add(id);}
        }
        if(available.isEmpty()) return;
        Button restore=button("ВОССТАНОВИТЬ УДАЛЁННЫЕ ЛОКАЛЬНО · "+available.size(),0xFF35415D,ACID);
        add(content,restore,8);
        restore.setOnClickListener(v->{
            Set<String> next=new HashSet<>(prefs.getStringSet("hidden_chats",new HashSet<>()));
            next.removeAll(available);
            prefs.edit().putStringSet("hidden_chats",next).apply();
            renderHome();
        });
    }

    private void deleteSelectedChats() {
        if(selectedChats.isEmpty()) return;
        final Set<String> deleting=new HashSet<>(selectedChats);
        showStatus("Удаляем выбранные чаты на сервере…");
        io.execute(()->{
            ArrayList<String> failed=new ArrayList<>();
            String token=sessionToken();
            for(String id:deleting){
                try{request("DELETE","/v1/conversations/"+id,null,token);}
                catch(Exception e){failed.add(id);}
            }
            runOnUiThread(()->{
                if(!failed.isEmpty()){
                    chatsLoaded=false;
                    selectedChats.clear();chatSelectionMode=false;
                    android.widget.Toast.makeText(this,"Не удалось удалить "+failed.size()+" чат(а). Список будет обновлён.",android.widget.Toast.LENGTH_LONG).show();
                    loadChats();
                    return;
                }
                JSONArray remaining=new JSONArray();
                for(int i=0;i<cachedChats.length();i++){
                    JSONObject chat=cachedChats.optJSONObject(i);
                    if(chat!=null&&!deleting.contains(chat.optString("id","")))remaining.put(chat);
                }
                cachedChats=remaining;
                Set<String> pinned=new HashSet<>(prefs.getStringSet("pinned_chats",new HashSet<>()));
                Set<String> hidden=new HashSet<>(prefs.getStringSet("hidden_chats",new HashSet<>()));
                pinned.removeAll(deleting);hidden.removeAll(deleting);
                prefs.edit().putStringSet("pinned_chats",pinned).putStringSet("hidden_chats",hidden).apply();
                selectedChats.clear();chatSelectionMode=false;chatsLoaded=true;
                renderHome();
                android.widget.Toast.makeText(this,"Чаты удалены с сервера из твоего списка.",android.widget.Toast.LENGTH_SHORT).show();
            });
        });
    }

    private void emptyState(String title,String subtitle) {
        LinearLayout empty=panel();empty.setGravity(Gravity.CENTER);empty.setPadding(dp(20),dp(28),dp(20),dp(28));
        add(content,empty,8);
        TextView orb=label("✦",30,CYAN,true);orb.setGravity(Gravity.CENTER);
        empty.addView(orb);
        add(empty,label(title,18,WHITE,true),10);
        add(empty,label(subtitle,12,MUTED,false),5);
    }

    private String trustedDevicePrefKey(String userId,String deviceId) {
        return "trusted_device."+userId+"."+deviceId;
    }

    private String trustedIdentityPrefKey(String userId,String deviceId) {
        return "trusted_identity."+userId+"."+deviceId;
    }

    private byte[] loadTrustedIdentityPublicKey(String userId,String deviceId)
            throws GeneralSecurityException {
        String fingerprint=prefs.getString(trustedDevicePrefKey(userId,deviceId),"");
        String encoded=prefs.getString(trustedIdentityPrefKey(userId,deviceId),"");
        if(fingerprint.isEmpty()||encoded.isEmpty())return null;
        final byte[] publicKey;
        try{publicKey=Base64.decode(encoded,Base64.NO_WRAP);}
        catch(IllegalArgumentException e){throw new GeneralSecurityException("Stored trusted identity encoding is invalid",e);}
        if(!fingerprint.equals(DeviceIdentity.fingerprint(publicKey)))
            throw new GeneralSecurityException("Stored trusted identity does not match its pinned fingerprint");
        return publicKey;
    }

    private void showUserSearch() {
        currentScreen="user_search";
        base(tx("НОВЫЙ ДИАЛОГ","NEW CHAT"));
        LinearLayout header=new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        add(root,header,3);
        Button back=button("‹",PANEL2,WHITE);
        header.addView(back,new LinearLayout.LayoutParams(dp(44),dp(44)));
        back.setOnClickListener(v->renderHome());
        LinearLayout heading=new LinearLayout(this);heading.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams hp=new LinearLayout.LayoutParams(0,-2,1);hp.leftMargin=dp(10);header.addView(heading,hp);
        heading.addView(label(tx("Найти пользователя","Find a user"),19,WHITE,true));
        add(heading,label(tx("Поиск по юзернейму","Search by username"),10,MUTED,false),2);
        LinearLayout searchRow=new LinearLayout(this);searchRow.setOrientation(LinearLayout.HORIZONTAL);searchRow.setGravity(Gravity.CENTER_VERTICAL);
        add(root,searchRow,14);
        EditText query=field("@username",false);
        searchRow.addView(query,new LinearLayout.LayoutParams(0,dp(48),1));
        Button find=button(tx("НАЙТИ","SEARCH"),PURPLE,WHITE);
        LinearLayout.LayoutParams fp=new LinearLayout.LayoutParams(dp(92),dp(48));fp.leftMargin=dp(7);searchRow.addView(find,fp);
        TextView hint=label(tx("Введи минимум 2 символа. Поиск ищет по части юзернейма.","Enter at least 2 characters. Search matches part of a username."),11,MUTED,false);
        add(root,hint,7);
        TextView resultStatus=label("",11,CYAN,false);add(root,resultStatus,10);
        LinearLayout results=new LinearLayout(this);results.setOrientation(LinearLayout.VERTICAL);add(root,results,3);
        find.setOnClickListener(v->searchUsers(query.getText().toString(),results,resultStatus));
        query.setOnEditorActionListener((v,action,event)->{searchUsers(query.getText().toString(),results,resultStatus);return true;});
        footer();
    }

    private void searchUsers(String raw,LinearLayout results,TextView statusLine) {
        String query=raw==null?"":raw.trim().replaceFirst("^@","");
        if(query.length()<2||query.length()>24||!query.matches("[A-Za-z0-9_]+")) {
            statusLine.setText(tx("Введи от 2 до 24 символов: латиница, цифры или _.","Use 2-24 characters: letters, digits or _."));
            return;
        }
        statusLine.setText(tx("Ищем пользователей…","Searching users…"));
        results.removeAllViews();
        io.execute(()->{
            try {
                JSONObject response=request("GET","/v1/users/search?q="+android.net.Uri.encode(query),null,sessionToken());
                JSONArray users=response.optJSONArray("users");
                runOnUiThread(()->{
                    if(!"user_search".equals(currentScreen))return;
                    results.removeAllViews();
                    int count=0;
                    if(users!=null)for(int i=0;i<users.length();i++){
                        JSONObject user=users.optJSONObject(i);if(user==null)continue;
                        String id=user.optString("id",""),name=user.optString("username","");
                        if(id.isEmpty()||name.isEmpty())continue;
                        LinearLayout card=panel();card.setOrientation(LinearLayout.HORIZONTAL);card.setGravity(Gravity.CENTER_VERTICAL);
                        add(results,card,6);
                        TextView avatar=label(initials(name),17,WHITE,true);avatar.setGravity(Gravity.CENTER);
                        avatar.setBackground(glass(0xCC604E91,0xCC32718B,50));
                        card.addView(avatar,new LinearLayout.LayoutParams(dp(44),dp(44)));
                        LinearLayout details=new LinearLayout(this);details.setOrientation(LinearLayout.VERTICAL);
                        LinearLayout.LayoutParams dp=new LinearLayout.LayoutParams(0,-2,1);dp.leftMargin=dp(11);card.addView(details,dp);
                        details.addView(label("@"+name,14,WHITE,true));
                        add(details,label(tx("Начать личный диалог","Start a private chat"),10,MUTED,false),3);
                        card.addView(label("›",22,CYAN,false));
                        card.setOnClickListener(v->startDirectChat(id,name));
                        count++;
                    }
                    statusLine.setText(count==0?tx("Никого не нашли. Проверь юзернейм.","No users found. Check the username."):tx("Найдено: ","Found: ")+count);
                });
            } catch(Exception e) {
                runOnUiThread(()->{if("user_search".equals(currentScreen))statusLine.setText(message(e));if(isUnauthorized(e))handleSessionFailure(e);});
            }
        });
    }

    private void startDirectChat(String userId,String usernameValue) {
        showStatus(tx("Создаём диалог…","Creating conversation…"));
        io.execute(()->{
            try {
                JSONObject body=new JSONObject();body.put("kind","direct");
                JSONArray members=new JSONArray();members.put(userId);body.put("members",members);
                JSONObject result=request("POST","/v1/conversations",body,sessionToken());
                String id=result.optString("id","");
                runOnUiThread(()->{
                    if(id.isEmpty()){showStatus(tx("Сервер не вернул ID диалога.","Server did not return a conversation ID."));return;}
                    boolean alreadyListed=false;
                    for(int i=0;i<cachedChats.length();i++){JSONObject item=cachedChats.optJSONObject(i);if(item!=null&&id.equals(item.optString("id",""))){alreadyListed=true;break;}}
                    if(!alreadyListed)try{JSONObject localChat=new JSONObject();localChat.put("id",id);localChat.put("kind","direct");localChat.put("title","@"+usernameValue);localChat.put("role","member");cachedChats.put(localChat);}catch(Exception ignored){}
                    chatsLoaded=true;
                    openConversation(id,"@"+usernameValue,"direct");
                });
            } catch(Exception e) {
                runOnUiThread(()->{showStatus(message(e));if(isUnauthorized(e))handleSessionFailure(e);});
            }
        });
    }

    private void showForwardPicker() {
        if(selectedMessageIds.isEmpty()||conversationMessageList==null)return;
        ArrayList<JSONObject> targets=new ArrayList<>();
        ArrayList<String> labels=new ArrayList<>();
        for(int i=0;i<cachedChats.length();i++){
            JSONObject chat=cachedChats.optJSONObject(i);if(chat==null)continue;
            String id=chat.optString("id","");
            if(id.isEmpty()||id.equals(activeConversationId)||!"direct".equals(chat.optString("kind","")))continue;
            String title=chat.optString("title","");
            if(title==null||title.trim().isEmpty()||"null".equalsIgnoreCase(title.trim()))title=tx("Личный чат","Private chat");
            targets.add(chat);labels.add(title);
        }
        if(targets.isEmpty()){
            android.widget.Toast.makeText(this,tx("Нет других личных диалогов для пересылки.","No other private chats available to forward to."),android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle(tx("Переслать в…","Forward to…"))
                .setItems(labels.toArray(new String[0]),(dialog,which)->{
                    if(which>=0&&which<targets.size())forwardSelectedMessagesTo(targets.get(which).optString("id",""));
                }).setNegativeButton(tx("ОТМЕНА","CANCEL"),null).show();
    }

    private void forwardSelectedMessagesTo(String destinationId) {
        if(destinationId==null||destinationId.isEmpty()||selectedMessageIds.isEmpty())return;
        ArrayList<JSONObject> selectedItems=new ArrayList<>();
        for(int i=0;i<conversationMessageList.getChildCount();i++){
            View row=conversationMessageList.getChildAt(i);Object tag=row.getTag();
            if(tag instanceof JSONObject){
                JSONObject item=(JSONObject)tag;
                if(selectedMessageIds.contains(item.optString("id",""))){
                    String value=item.optString("text","");
                    if(!value.isEmpty())selectedItems.add(item);
                }
            }
        }
        if(selectedItems.isEmpty())return;
        updateMessageSelectionUi();
        if(conversationMessageStatus!=null)conversationMessageStatus.setText(tx("Пересылаем сообщения…","Forwarding messages…"));
        io.execute(()->{
            int sent=0;String failure=null;
            try{
                for(JSONObject item:selectedItems){
                    String sourceId=item.optString("id",UUID.randomUUID().toString());
                    String forwarded="↪ Переслано из «"+activeConversationTitle+"»:\n"+item.optString("text","");
                    sendEncryptedTextToConversation(destinationId,forwarded,sourceId);sent++;
                }
            }catch(Exception e){failure=message(e);}
            final int sentCount=sent;final String error=failure;
            runOnUiThread(()->{
                if(error==null){
                    clearMessageSelection();
                    if(conversationMessageStatus!=null)conversationMessageStatus.setText(tx("Переслано сообщений: ","Messages forwarded: ")+sentCount);
                    android.widget.Toast.makeText(this,tx("Сообщения пересланы","Messages forwarded"),android.widget.Toast.LENGTH_SHORT).show();
                }else{
                    if(conversationMessageStatus!=null)conversationMessageStatus.setText(tx("Переслано: ","Forwarded: ")+sentCount+" · "+error);
                }
            });
        });
    }

    private void sendEncryptedTextToConversation(String conversationId,String messageText,String sourceMessageId)throws Exception {
        String token=sessionToken();
        JSONObject me=request("GET","/v1/me",null,token);
        String myId=me.optString("id",""),myDeviceId=stableDeviceId();
        JSONObject membersResponse=request("GET","/v1/conversations/"+conversationId+"/members",null,token);
        JSONArray members=membersResponse.optJSONArray("members");
        String peerId="";
        if(members!=null)for(int i=0;i<members.length();i++){
            JSONObject member=members.optJSONObject(i);
            if(member!=null&&!myId.equals(member.optString("userId",""))){
                if(!peerId.isEmpty())throw new GeneralSecurityException("Forward target is not a one-to-one chat.");
                peerId=member.optString("userId","");
            }
        }
        if(peerId.isEmpty()){
            String stableId=UUID.nameUUIDFromBytes((conversationId+":"+sourceMessageId).getBytes(StandardCharsets.UTF_8)).toString();
            JSONObject selfBody=new JSONObject();
            selfBody.put("ciphertext",Aes256Gcm.encrypt(messageText,selfMessageAad(conversationId)));
            selfBody.put("clientMessageId",stableId);
            request("POST","/v1/conversations/"+conversationId+"/messages",selfBody,token);
            return;
        }
        List<PreKeyApiClient.DeviceBundle> devices=PreKeyApiClient.fetchDeviceBundles(API,conversationId,peerId,token);
        if(devices.isEmpty()||devices.size()>3)throw new GeneralSecurityException("У получателя нет доступных ключей устройства.");
        JSONArray envelopes=new JSONArray();
        ArrayList<String> claimKeys=new ArrayList<>();
        for(PreKeyApiClient.DeviceBundle device:devices){
            String pinned=prefs.getString(trustedDevicePrefKey(device.accountId,device.deviceId),"");
            if(pinned.isEmpty()||!pinned.equals(device.identityFingerprint))
                throw new GeneralSecurityException("Сначала подтверди отпечаток устройства получателя.");
            PreKeyApiClient.TrustedDeviceBundle trusted=device.verifyAndTrust(pinned,System.currentTimeMillis()/1000L);
            if(trusted==null)throw new GeneralSecurityException("Ключ устройства получателя недействителен.");
            String claimKey=pendingClaimKey(conversationId,device.deviceId);
            String requestId=prefs.getString(claimKey,null);
            if(requestId==null){requestId=UUID.randomUUID().toString();if(!prefs.edit().putString(claimKey,requestId).commit())throw new GeneralSecurityException("Не удалось сохранить запрос ключа.");}
            claimKeys.add(claimKey);
            PreKeyApiClient.Claim claim=PreKeyApiClient.claim(API,conversationId,trusted,myDeviceId,requestId,token);
            if(claim.oneTimePreKey==null)throw new GeneralSecurityException("У получателя закончились одноразовые ключи.");
            envelopes.put(KchMessageEnvelope.encrypt(messageText,conversationId,myId,myDeviceId,
                    device.accountId,device.deviceId,claim.oneTimePreKey.keyId,claim.oneTimePreKey.getPublicKeyEncoded()));
        }
        JSONObject packet=new JSONObject();packet.put("v",1);packet.put("envelopes",envelopes);
        JSONObject body=new JSONObject();body.put("ciphertext",packet.toString());
        String stableId=UUID.nameUUIDFromBytes((conversationId+":"+sourceMessageId).getBytes(StandardCharsets.UTF_8)).toString();
        body.put("clientMessageId",stableId);
        JSONObject sent=request("POST","/v1/conversations/"+conversationId+"/messages",body,token);
        JSONObject cached=new JSONObject();cached.put("id",sent.optString("id",""));cached.put("text",messageText);
        cached.put("senderUserId",myId);cached.put("createdAt",sent.optLong("createdAt",System.currentTimeMillis()/1000L));
        LocalMessageCache.put(this,conversationId,cached);
        SharedPreferences.Editor editor=prefs.edit();for(String key:claimKeys)editor.remove(key);editor.apply();
    }

    private void openConversation(String id,String title,String kind) {
        activeConversationId=id;
        activeConversationTitle=title;
        activeConversationKind=kind;
        messageSelectionMode=false;selectedMessageIds.clear();
        currentScreen="conversation";
        base("");
        ScrollView outerScroll=(ScrollView)root.getParent();
        FrameLayout screenFrame=(FrameLayout)outerScroll.getParent();
        outerScroll.removeView(root);
        screenFrame.removeView(outerScroll);
        screenFrame.addView(root,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout top=new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        add(root,top,4);
        Button back=button("‹",PANEL2,WHITE);
        top.addView(back,new LinearLayout.LayoutParams(dp(42),dp(44)));
        back.setOnClickListener(v->{
            activeConversationId="";
            conversationMessageList=null;conversationMessageInput=null;
            conversationMessageStatus=null;conversationMessageScroll=null;
            conversationMessageComposer=null;conversationSelectionBar=null;
            conversationSending=false;conversationSendToken="";
            queuedConversationChunks=null;queuedConversationChunkIndex=0;
            clearMessageSelectionState();renderHome();
        });
        LinearLayout titleColumn=new LinearLayout(this);
        titleColumn.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams titleParams=new LinearLayout.LayoutParams(0,-2,1);
        titleParams.leftMargin=dp(9);top.addView(titleColumn,titleParams);
        titleColumn.addView(label(title,18,WHITE,true));
        add(titleColumn,label(tx("был(а) недавно","last seen recently"),10,MUTED,false),2);
        Button audio=button("☎",PANEL2,CYAN);
        LinearLayout.LayoutParams callParams=new LinearLayout.LayoutParams(dp(42),dp(42));
        callParams.leftMargin=dp(4);top.addView(audio,callParams);
        audio.setOnClickListener(v->showCallPreparation(false));
        Button video=button("▣",PANEL2,PURPLE);
        LinearLayout.LayoutParams videoParams=new LinearLayout.LayoutParams(dp(42),dp(42));
        videoParams.leftMargin=dp(4);top.addView(video,videoParams);
        video.setOnClickListener(v->showCallPreparation(true));

        LinearLayout security=panel();
        security.setPadding(dp(11),dp(8),dp(11),dp(8));
        add(root,security,7);
        TextView statusLine=label(tx("Защита и устройства","Security and devices"),11,CYAN,true);
        security.addView(statusLine);
        LinearLayout devices=new LinearLayout(this);devices.setOrientation(LinearLayout.VERTICAL);
        devices.setVisibility(View.GONE);add(security,devices,5);
        Button deviceToggle=button(tx("ПРОВЕРИТЬ УСТРОЙСТВА","CHECK DEVICES"),PANEL2,MUTED);
        add(security,deviceToggle,5);
        deviceToggle.setOnClickListener(v->{
            devices.setVisibility(devices.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE);
            if(devices.getChildCount()==0)loadConversationDevices(id,devices,statusLine);
        });

        LinearLayout messagesCard=panel();
        messagesCard.setPadding(dp(10),dp(10),dp(10),dp(10));
        add(root,messagesCard,8);
        conversationSelectionBar=new LinearLayout(this);
        conversationSelectionBar.setOrientation(LinearLayout.HORIZONTAL);
        conversationSelectionBar.setGravity(Gravity.CENTER_VERTICAL);
        conversationSelectionBar.setVisibility(View.GONE);
        messagesCard.addView(conversationSelectionBar);
        conversationSelectionCount=label("",13,ACID,true);
        conversationSelectionBar.addView(conversationSelectionCount,new LinearLayout.LayoutParams(0,dp(42),1));
        Button copySelected=button(tx("КОПИРОВАТЬ","COPY"),PANEL2,WHITE);
        conversationSelectionBar.addView(copySelected,new LinearLayout.LayoutParams(-2,dp(40)));
        Button forwardSelected=button(tx("ПЕРЕСЛАТЬ","FORWARD"),PURPLE,WHITE);
        LinearLayout.LayoutParams forwardParams=new LinearLayout.LayoutParams(-2,dp(40));forwardParams.leftMargin=dp(5);
        conversationSelectionBar.addView(forwardSelected,forwardParams);
        Button cancelSelected=button("×",PANEL2,MUTED);
        LinearLayout.LayoutParams cancelParams=new LinearLayout.LayoutParams(dp(40),dp(40));
        cancelParams.leftMargin=dp(5);conversationSelectionBar.addView(cancelSelected,cancelParams);
        copySelected.setOnClickListener(v->copySelectedMessages());
        forwardSelected.setOnClickListener(v->showForwardPicker());
        cancelSelected.setOnClickListener(v->clearMessageSelection());

        conversationMessageStatus=label(tx("Загружаем историю…","Loading messages…"),10,MUTED,false);
        add(messagesCard,conversationMessageStatus,4);
        conversationMessageScroll=new ScrollView(this);
        conversationMessageScroll.setFillViewport(false);
        conversationMessageList=new LinearLayout(this);
        conversationMessageList.setOrientation(LinearLayout.VERTICAL);
        conversationMessageScroll.addView(conversationMessageList);
        messagesCard.addView(conversationMessageScroll,new LinearLayout.LayoutParams(-1,dp(390)));
        conversationMessageComposer=new LinearLayout(this);
        conversationMessageComposer.setOrientation(LinearLayout.HORIZONTAL);
        conversationMessageComposer.setGravity(Gravity.CENTER_VERTICAL);
        add(messagesCard,conversationMessageComposer,8);
        conversationMessageInput=field(tx("Сообщение","Message"),false);
        conversationMessageComposer.addView(conversationMessageInput,new LinearLayout.LayoutParams(0,dp(48),1));
        Button send=button("➤",PURPLE,WHITE);
        LinearLayout.LayoutParams sendParams=new LinearLayout.LayoutParams(dp(52),dp(48));
        sendParams.leftMargin=dp(6);conversationMessageComposer.addView(send,sendParams);
        send.setOnClickListener(v->sendConversationMessage());
        conversationMessageInput.setOnEditorActionListener((v,action,event)->{sendConversationMessage();return true;});
        footer();
        loadConversationDevices(id,devices,statusLine);
        loadConversationMessages(id,conversationMessageList,conversationMessageStatus);
    }

    private void clearMessageSelectionState() {
        messageSelectionMode=false;
        selectedMessageIds.clear();
    }

    private void updateMessageSelectionUi() {
        if(conversationSelectionBar!=null)conversationSelectionBar.setVisibility(messageSelectionMode?View.VISIBLE:View.GONE);
        if(conversationSelectionCount!=null)conversationSelectionCount.setText(tx("Выбрано: ","Selected: ")+selectedMessageIds.size());
        if(conversationMessageComposer!=null)conversationMessageComposer.setVisibility(messageSelectionMode?View.GONE:View.VISIBLE);
    }

    private void refreshMessageSelectionStyles() {
        if(conversationMessageList==null)return;
        for(int i=0;i<conversationMessageList.getChildCount();i++){
            View child=conversationMessageList.getChildAt(i);
            if(!(child instanceof LinearLayout))continue;
            Object data=child.getTag();
            if(!(data instanceof JSONObject))continue;
            String id=((JSONObject)data).optString("id","");
            LinearLayout row=(LinearLayout)child;
            if(row.getChildCount()==0||!(row.getChildAt(0) instanceof LinearLayout))continue;
            LinearLayout bubble=(LinearLayout)row.getChildAt(0);
            boolean own=Boolean.TRUE.equals(bubble.getTag());
            boolean selected=selectedMessageIds.contains(id);
            GradientDrawable bg=glass(selected?0xFF485A82:(own?0xDD51417C:0xDD252B43),
                    selected?0xFF514477:(own?0xCC342E55:0xCC1B2236),18);
            if(selected)bg.setStroke(dp(2),ACID);
            bubble.setBackground(bg);
        }
    }

    private void clearMessageSelection() {
        clearMessageSelectionState();
        refreshMessageSelectionStyles();
        updateMessageSelectionUi();
    }

    private void toggleMessageSelection(String id) {
        if(!messageSelectionMode)messageSelectionMode=true;
        if(selectedMessageIds.contains(id))selectedMessageIds.remove(id);else selectedMessageIds.add(id);
        if(selectedMessageIds.isEmpty())messageSelectionMode=false;
        refreshMessageSelectionStyles();
        updateMessageSelectionUi();
    }

    private void copySelectedMessages() {
        if(selectedMessageIds.isEmpty())return;
        StringBuilder copied=new StringBuilder();
        for(int i=0;i<conversationMessageList.getChildCount();i++){
            View row=conversationMessageList.getChildAt(i);
            Object tag=row.getTag();
            if(tag instanceof JSONObject){
                JSONObject item=(JSONObject)tag;
                if(selectedMessageIds.contains(item.optString("id",""))){
                    if(copied.length()>0)copied.append("\n");
                    copied.append(item.optString("text",""));
                }
            }
        }
        if(copied.length()>0){
            android.content.ClipboardManager clipboard=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("KCH messages",copied.toString()));
            android.widget.Toast.makeText(this,tx("Сообщения скопированы","Messages copied"),android.widget.Toast.LENGTH_SHORT).show();
        }
        clearMessageSelection();
    }

    private void showCallPreparation(boolean videoCall) {
        showSettingsInfo(tx("ЗВОНКИ","CALLS"),
                videoCall?tx("Видео-звонки: интерфейс подготовлен, но передача аудио/видео ещё не подключена. Следующий этап: WebRTC и серверная сигнализация.","Video calls: the UI entry point is ready, but audio/video transport is not connected. Next: WebRTC and server signaling.")
                :tx("Аудиозвонки: интерфейс подготовлен, но передача аудио ещё не подключена. Следующий этап: WebRTC, разрешение микрофона и серверная сигнализация.","Audio calls: the UI entry point is ready, but audio transport is not connected. Next: WebRTC, microphone permission and server signaling."));
    }

    private void loadConversationDevices(String conversationId,LinearLayout devices,TextView statusLine) {
        devices.removeAllViews();
        statusLine.setText("Проверяем участников и их ключи…");
        io.execute(()->{
            try {
                String token=sessionToken();
                JSONObject me=request("GET","/v1/me",null,token);
                String myId=me.optString("id","");
                String myDeviceId=stableDeviceId();
                if(LocalOneTimePreKeyStore.countForDevice(this,myId,myDeviceId)<20){
                    try{publishPrekeys(myId,myDeviceId,token);}catch(Exception ignored){}
                }
                JSONObject membersResponse=request("GET","/v1/conversations/"+conversationId+"/members",null,token);
                JSONArray members=membersResponse.optJSONArray("members");
                ArrayList<JSONObject> peers=new ArrayList<>();
                if(members!=null)for(int i=0;i<members.length();i++){
                    JSONObject member=members.optJSONObject(i);
                    if(member!=null&&!myId.equals(member.optString("userId","")))peers.add(member);
                }
                ArrayList<PreKeyApiClient.DeviceBundle> bundles=new ArrayList<>();
                ArrayList<String> owners=new ArrayList<>();
                for(JSONObject peer:peers){
                    String userId=peer.optString("userId","");
                    List<PreKeyApiClient.DeviceBundle> found=PreKeyApiClient.fetchDeviceBundles(API,conversationId,userId,token);
                    for(PreKeyApiClient.DeviceBundle bundle:found){
                        if(!bundle.verify(bundle.identityFingerprint,System.currentTimeMillis()/1000L))
                            throw new GeneralSecurityException("Подпись ключа устройства недействительна.");
                        bundles.add(bundle);owners.add(peer.optString("username",userId));
                    }
                }
                String avatarSyncError="";
                try{shareAvatarKeyWithDevices(myId,conversationId,bundles,token);}
                catch(Exception avatarError){avatarSyncError=message(avatarError);}
                final String avatarSyncNotice=avatarSyncError;
                HashMap<String,Bitmap> peerAvatars=new HashMap<>();
                for(JSONObject peer:peers){
                    String peerId=peer.optString("userId","");
                    try{
                        Bitmap avatar=loadPeerAvatar(peerId,conversationId,myId,bundles,token);
                        if(avatar!=null)peerAvatars.put(peerId,avatar);
                    }catch(Exception ignored){}
                }
                runOnUiThread(()->{
                    if(!"conversation".equals(currentScreen)||!conversationId.equals(activeConversationId))return;
                    devices.removeAllViews();
                    if(bundles.isEmpty()){
                        statusLine.setText("У собеседника пока нет зарегистрированного устройства с опубликованными ключами.");
                        return;
                    }
                    int trusted=0;
                    for(int i=0;i<bundles.size();i++){
                        PreKeyApiClient.DeviceBundle bundle=bundles.get(i);
                        String owner=owners.get(i);
                        String key=trustedDevicePrefKey(bundle.accountId,bundle.deviceId);
                        String saved=prefs.getString(key,"");
                        boolean matches=saved.equals(bundle.identityFingerprint);
                        if(matches){
                            trusted++;
                            if(prefs.getString(trustedIdentityPrefKey(bundle.accountId,bundle.deviceId),"").isEmpty()){
                                prefs.edit().putString(trustedIdentityPrefKey(bundle.accountId,bundle.deviceId),
                                        Base64.encodeToString(bundle.getIdentityPublicKey(),Base64.NO_WRAP)).apply();
                            }
                        }
                        LinearLayout deviceCard=panel();add(devices,deviceCard,8);
                        add(deviceCard,label("@"+owner+" · устройство",13,WHITE,true),2);
                        Bitmap peerAvatar=peerAvatars.get(bundle.accountId);
                        if(peerAvatar!=null){
                            ImageView avatarView=new ImageView(MainActivity.this);
                            avatarView.setScaleType(ImageView.ScaleType.CENTER_CROP);
                            avatarView.setImageBitmap(peerAvatar);
                            avatarView.setBackground(glass(0xCC604E91,0xCC32718B,50));
                            avatarView.setClipToOutline(true);
                            LinearLayout.LayoutParams avatarParams=new LinearLayout.LayoutParams(dp(56),dp(56));
                            avatarParams.topMargin=dp(8);
                            deviceCard.addView(avatarView,avatarParams);
                        }
                        TextView fingerprint=label(bundle.identityFingerprint,11,CYAN,false);
                        fingerprint.setTextIsSelectable(true);
                        add(deviceCard,fingerprint,7);
                        add(deviceCard,label("Одноразовых ключей: "+bundle.availableOneTimePreKeys,10,MUTED,false),6);
                        if(matches){
                            add(deviceCard,label("Отпечаток совпадает с сохранённым.",11,ACID,true),8);
                        }else{
                            add(deviceCard,label(saved.isEmpty()?"Сверь этот отпечаток с собеседником перед подтверждением.":"КЛЮЧ ИЗМЕНИЛСЯ. Не подтверждай его, пока не сверишь новый отпечаток.",11,0xFFFFB36B,true),8);
                            Button pin=button(saved.isEmpty()?"Я СВЕРИЛ ОТПЕЧАТОК":"ПОДТВЕРДИТЬ НОВЫЙ КЛЮЧ",PURPLE,WHITE);
                            add(deviceCard,pin,8);
                            pin.setOnClickListener(v->new android.app.AlertDialog.Builder(MainActivity.this)
                                    .setTitle("Подтвердить устройство?")
                                    .setMessage("Подтверди только если полный отпечаток выше совпадает с тем, который собеседник показал тебе по независимому каналу. Иначе переписка может быть перехвачена.")
                                    .setNegativeButton("ОТМЕНА",(dialog,which)->{})
                                    .setPositiveButton("ПОДТВЕРЖДАЮ",(dialog,which)->{
                                        prefs.edit()
                                                .putString(key,bundle.identityFingerprint)
                                                .putString(trustedIdentityPrefKey(bundle.accountId,bundle.deviceId),
                                                        Base64.encodeToString(bundle.getIdentityPublicKey(),Base64.NO_WRAP))
                                                .apply();
                                        loadConversationDevices(conversationId,devices,statusLine);
                                        loadConversationMessages(conversationId,conversationMessageList,conversationMessageStatus);
                                    }).show());
                        }
                    }
                    statusLine.setText("Устройств: "+bundles.size()+" · подтверждено: "+trusted+
                            (avatarSyncNotice.isEmpty()?"":" · ключ аватара не отправлен: "+avatarSyncNotice));
                });
            }catch(Exception e){
                runOnUiThread(()->{
                    if(!"conversation".equals(currentScreen)||!conversationId.equals(activeConversationId))return;
                    statusLine.setText(message(e));
                    if(isUnauthorized(e))handleSessionFailure(e);
                });
            }
        });
    }

    private String pendingMessageIdKey(String conversationId) {
        return "pending_message_id."+conversationId;
    }

    private String pendingMessageHashKey(String conversationId) {
        return "pending_message_hash."+conversationId;
    }

    private String pendingClaimKey(String conversationId,String deviceId) {
        return "pending_claim."+conversationId+"."+deviceId;
    }

    private String sha256Hex(String value) throws GeneralSecurityException {
        byte[] digest=MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder out=new StringBuilder();
        for(byte b:digest)out.append(String.format(java.util.Locale.US,"%02x",b&0xff));
        return out.toString();
    }

    private ArrayList<String> splitUtf8Messages(String text,int maxBytes) throws GeneralSecurityException {
        ArrayList<String> chunks=new ArrayList<>();
        StringBuilder current=new StringBuilder();
        int bytes=0;
        for(int offset=0;offset<text.length();){
            int cp=text.codePointAt(offset);
            String unit=new String(Character.toChars(cp));
            int unitBytes=unit.getBytes(StandardCharsets.UTF_8).length;
            if(bytes+unitBytes>maxBytes && current.length()>0){
                chunks.add(current.toString());
                current.setLength(0);
                bytes=0;
            }
            if(unitBytes>maxBytes) throw new GeneralSecurityException("A single character exceeds the message limit");
            current.append(unit);
            bytes+=unitBytes;
            offset+=Character.charCount(cp);
        }
        if(current.length()>0) chunks.add(current.toString());
        return chunks;
    }

    private void sendConversationMessage() {
        if(conversationMessageInput==null||activeConversationId.isEmpty())return;
        if(conversationSending)return;
        if(!"direct".equals(activeConversationKind)){
            if(conversationMessageStatus!=null)conversationMessageStatus.setText("Пока поддерживаются только личные диалоги. Для групп нужна отдельная схема групповых ключей.");
            return;
        }
        String plain=conversationMessageInput.getText().toString().trim();
        if(plain.isEmpty())return;
        if(queuedConversationChunks!=null &&
                (queuedConversationChunkIndex>=queuedConversationChunks.size() ||
                 !plain.equals(queuedConversationChunks.get(queuedConversationChunkIndex)))){
            conversationMessageInput.setText(queuedConversationChunks.get(queuedConversationChunkIndex));
            conversationMessageStatus.setText("Сначала заверши отправку уже разделённого текста. Текущая часть восстановлена.");
            return;
        }
        if(queuedConversationChunks==null && plain.getBytes(StandardCharsets.UTF_8).length>2500){
            try {
                queuedConversationChunks=splitUtf8Messages(plain,2500);
                queuedConversationChunkIndex=0;
                conversationMessageInput.setText(queuedConversationChunks.get(0));
                conversationMessageStatus.setText("Длинный текст разделён на "+queuedConversationChunks.size()+" сообщения. Отправляем по порядку…");
                sendConversationMessage();
            } catch(Exception splitError) {
                conversationMessageStatus.setText("Не удалось разделить текст на сообщения.");
            }
            return;
        }
        final String conversationId=activeConversationId;
        final String digest;
        try{digest=sha256Hex(plain);}catch(Exception e){conversationMessageStatus.setText(message(e));return;}
        String pendingId=prefs.getString(pendingMessageIdKey(conversationId),null);
        String pendingHash=prefs.getString(pendingMessageHashKey(conversationId),null);
        if(pendingId!=null&&!digest.equals(pendingHash)){
            conversationMessageStatus.setText("Есть незавершённая отправка. Повтори исходный текст, чтобы безопасно завершить её без дубля.");
            return;
        }
        if(pendingId==null){
            pendingId=UUID.randomUUID().toString();
            if(!prefs.edit().putString(pendingMessageIdKey(conversationId),pendingId)
                    .putString(pendingMessageHashKey(conversationId),digest).commit()){
                conversationMessageStatus.setText("Не удалось сохранить идентификатор отправки.");
                return;
            }
        }
        final String clientMessageId=pendingId;
        final String messageText=plain;
        final EditText targetInput=conversationMessageInput;
        final LinearLayout targetList=conversationMessageList;
        final TextView targetStatus=conversationMessageStatus;
        conversationSending=true;
        conversationSendToken=UUID.randomUUID().toString();
        final String sendToken=conversationSendToken;
        targetInput.setEnabled(false);
        conversationMessageStatus.setText("Проверяем устройства и создаём зашифрованные конверты…");
        io.execute(()->{
            ArrayList<String> claimKeys=new ArrayList<>();
            try{
                String token=sessionToken();
                JSONObject me=request("GET","/v1/me",null,token);
                String myId=me.optString("id","");
                String myDeviceId=stableDeviceId();
                JSONObject membersResponse=request("GET","/v1/conversations/"+conversationId+"/members",null,token);
                JSONArray members=membersResponse.optJSONArray("members");
                String peerId="";
                if(members!=null)for(int i=0;i<members.length();i++){
                    JSONObject member=members.optJSONObject(i);
                    if(member!=null&&!myId.equals(member.optString("userId",""))){
                        if(!peerId.isEmpty())throw new GeneralSecurityException("В личном диалоге обнаружено больше одного собеседника.");
                        peerId=member.optString("userId","");
                    }
                }
                if(peerId.isEmpty())throw new GeneralSecurityException("Собеседник не найден.");
                List<PreKeyApiClient.DeviceBundle> devices=PreKeyApiClient.fetchDeviceBundles(
                        API,conversationId,peerId,token);
                if(devices.isEmpty())throw new GeneralSecurityException("У собеседника нет опубликованных ключей. Пусть он откроет K.C.H. и обновит регистрацию устройства.");
                if(devices.size()>3)throw new GeneralSecurityException("Слишком много устройств у собеседника. Пока поддерживается максимум три.");
                JSONArray envelopes=new JSONArray();
                for(PreKeyApiClient.DeviceBundle device:devices){
                    String pinned=prefs.getString(trustedDevicePrefKey(device.accountId,device.deviceId),"");
                    if(pinned.isEmpty()||!pinned.equals(device.identityFingerprint))
                        throw new GeneralSecurityException("Сначала сверь и подтверди отпечаток каждого устройства собеседника.");
                    PreKeyApiClient.TrustedDeviceBundle trusted=device.verifyAndTrust(
                            pinned,System.currentTimeMillis()/1000L);
                    if(trusted==null)throw new GeneralSecurityException("Ключ устройства собеседника недействителен или истёк.");
                    String claimKey=pendingClaimKey(conversationId,device.deviceId);
                    String requestId=prefs.getString(claimKey,null);
                    if(requestId==null){
                        requestId=UUID.randomUUID().toString();
                        if(!prefs.edit().putString(claimKey,requestId).commit())
                            throw new GeneralSecurityException("Не удалось сохранить запрос ключа.");
                    }
                    claimKeys.add(claimKey);
                    PreKeyApiClient.Claim claim=PreKeyApiClient.claim(
                            API,conversationId,trusted,myDeviceId,requestId,token);
                    if(claim.oneTimePreKey==null){
                        prefs.edit().remove(claimKey).commit();
                        claimKeys.remove(claimKey);
                        throw new GeneralSecurityException("У собеседника закончились одноразовые ключи. Он должен обновить их публикацию.");
                    }
                    JSONObject envelope=KchMessageEnvelope.encrypt(
                            messageText,conversationId,myId,myDeviceId,
                            device.accountId,device.deviceId,claim.oneTimePreKey.keyId,
                            claim.oneTimePreKey.getPublicKeyEncoded());
                    envelopes.put(envelope);
                }
                JSONObject packet=new JSONObject();
                packet.put("v",1);
                packet.put("envelopes",envelopes);
                String encoded=packet.toString();
                if(encoded.length()>20000)throw new GeneralSecurityException("Зашифрованный пакет превышает лимит сервера.");
                JSONObject body=new JSONObject();
                body.put("ciphertext",encoded);
                body.put("clientMessageId",clientMessageId);
                JSONObject sent=request("POST","/v1/conversations/"+conversationId+"/messages",body,token);
                JSONObject cached=new JSONObject();
                cached.put("id",sent.optString("id",""));
                cached.put("text",messageText);
                cached.put("senderUserId",myId);
                cached.put("createdAt",sent.optLong("createdAt",System.currentTimeMillis()/1000L));
                LocalMessageCache.put(this,conversationId,cached);
                SharedPreferences.Editor editor=prefs.edit()
                        .remove(pendingMessageIdKey(conversationId))
                        .remove(pendingMessageHashKey(conversationId));
                for(String key:claimKeys)editor.remove(key);
                editor.commit();
                runOnUiThread(()->{
                    if(sendToken.equals(conversationSendToken))conversationSending=false;
                    if(targetInput!=null) targetInput.setEnabled(true);
                    if(queuedConversationChunks!=null &&
                            queuedConversationChunkIndex+1<queuedConversationChunks.size()){
                        queuedConversationChunkIndex++;
                        if(targetInput!=null) targetInput.setText(queuedConversationChunks.get(queuedConversationChunkIndex));
                        if(targetStatus!=null) targetStatus.setText("Отправлено "+queuedConversationChunkIndex+" из "+queuedConversationChunks.size()+" частей…");
                        targetInput.post(()->sendConversationMessage());
                    } else {
                        if(queuedConversationChunks!=null){
                            queuedConversationChunks=null;
                            queuedConversationChunkIndex=0;
                        }
                        if(targetInput!=null) targetInput.setText("");
                        if(targetList!=null&&targetStatus!=null)
                            loadConversationMessages(conversationId,targetList,targetStatus);
                    }
                });
            }catch(Exception e){
                runOnUiThread(()->{
                    if(sendToken.equals(conversationSendToken))conversationSending=false;
                    if(targetInput!=null)targetInput.setEnabled(true);
                    if(targetStatus!=null)targetStatus.setText(message(e));
                    if(isUnauthorized(e))handleSessionFailure(e);
                });
            }
        });
    }

    private JSONObject findCachedMessage(JSONArray cache,String id) {
        if(cache==null||id==null)return null;
        for(int i=0;i<cache.length();i++){
            JSONObject item=cache.optJSONObject(i);
            if(item!=null&&id.equals(item.optString("id","")))return item;
        }
        return null;
    }

    private void loadConversationMessages(String conversationId,LinearLayout list,TextView statusLine) {
        if(list==null||statusLine==null||conversationId==null||conversationId.isEmpty())return;
        statusLine.setText("Загружаем зашифрованную историю…");
        io.execute(()->{
            try{
                String token=sessionToken();
                JSONObject me=request("GET","/v1/me",null,token);
                String myId=me.optString("id","");
                String myDeviceId=stableDeviceId();
                JSONArray response=request("GET","/v1/conversations/"+conversationId+"/messages",null,token)
                        .optJSONArray("messages");
                JSONArray cache=LocalMessageCache.load(this,conversationId);
                ArrayList<JSONObject> visible=new ArrayList<>();
                HashMap<String,List<PreKeyApiClient.DeviceBundle>> senderDeviceCache=new HashMap<>();
                int locked=0;
                if(response!=null){
                    for(int i=0;i<response.length();i++){
                        JSONObject row=response.optJSONObject(i);
                        if(row==null)continue;
                        String messageId=row.optString("id","");
                        JSONObject local=findCachedMessage(cache,messageId);
                        if(local==null){
                            try{
                                JSONObject packet=new JSONObject(row.optString("ciphertext",""));
                                JSONArray envelopes=packet.optJSONArray("envelopes");
                                JSONObject envelope=null;
                                if(envelopes!=null)for(int j=0;j<envelopes.length();j++){
                                    JSONObject candidate=envelopes.optJSONObject(j);
                                    if(candidate!=null&&myDeviceId.equals(candidate.optString("recipientDeviceId",""))){
                                        envelope=candidate;break;
                                    }
                                }
                                if(envelope==null){locked++;continue;}
                                String senderId=row.optString("sender_user_id","");
                                String senderDeviceId=envelope.optString("senderDeviceId","");
                                String pinned=prefs.getString(trustedDevicePrefKey(senderId,senderDeviceId),"");
                                byte[] senderIdentity=loadTrustedIdentityPublicKey(senderId,senderDeviceId);
                                if(senderIdentity==null){
                                    List<PreKeyApiClient.DeviceBundle> senderDevices=senderDeviceCache.get(senderId);
                                    if(senderDevices==null){
                                        senderDevices=PreKeyApiClient.fetchDeviceBundles(API,conversationId,senderId,token);
                                        senderDeviceCache.put(senderId,senderDevices);
                                    }
                                    for(PreKeyApiClient.DeviceBundle candidate:senderDevices){
                                        if(candidate.deviceId.equals(senderDeviceId)&&
                                                pinned.equals(candidate.identityFingerprint)&&
                                                pinned.equals(DeviceIdentity.fingerprint(candidate.getIdentityPublicKey()))){
                                            senderIdentity=candidate.getIdentityPublicKey();
                                            prefs.edit().putString(trustedIdentityPrefKey(senderId,senderDeviceId),
                                                    Base64.encodeToString(senderIdentity,Base64.NO_WRAP)).apply();
                                            break;
                                        }
                                    }
                                }
                                if(senderIdentity==null||pinned.isEmpty())
                                    throw new GeneralSecurityException("Отпечаток отправителя не подтверждён или ключ устройства больше недоступен.");
                                String prekeyId=envelope.optString("recipientPreKeyId","");
                                LocalOneTimePreKeyStore.StoredOneTimePreKey localKey=
                                        LocalOneTimePreKeyStore.load(this,myId,myDeviceId,prekeyId);
                                String plain=KchMessageEnvelope.decrypt(envelope,conversationId,
                                        senderId,senderDeviceId,myId,myDeviceId,prekeyId,
                                        localKey.keyPair.getPrivate(),senderIdentity);
                                local=new JSONObject();
                                local.put("id",messageId);
                                local.put("text",plain);
                                local.put("senderUserId",senderId);
                                local.put("createdAt",row.optLong("created_at",0));
                                LocalMessageCache.put(this,conversationId,local);
                                if(LocalOneTimePreKeyStore.STATUS_PUBLISHED.equals(localKey.status))
                                    LocalOneTimePreKeyStore.markConsumed(this,prekeyId);
                                LocalOneTimePreKeyStore.deleteConsumed(this,prekeyId);
                                try{publishPrekeys(myId,myDeviceId,token);}catch(Exception ignored){}
                                cache.put(local);
                            }catch(Exception decryptError){locked++;continue;}
                        }
                        visible.add(local);
                    }
                }
                final int lockedCount=locked;
                runOnUiThread(()->{
                    if(!"conversation".equals(currentScreen)||!conversationId.equals(activeConversationId)||
                            conversationMessageList!=list)return;
                    list.removeAllViews();
                    for(JSONObject item:visible){
                        String messageId=item.optString("id","");
                        boolean own=myId.equals(item.optString("senderUserId",""));
                        boolean selected=selectedMessageIds.contains(messageId);
                        LinearLayout row=new LinearLayout(this);
                        row.setOrientation(LinearLayout.HORIZONTAL);
                        row.setGravity(own?Gravity.RIGHT:Gravity.LEFT);
                        row.setTag(item);
                        add(list,row,4);
                        LinearLayout bubble=new LinearLayout(this);
                        bubble.setOrientation(LinearLayout.VERTICAL);
                        bubble.setPadding(dp(13),dp(10),dp(13),dp(10));
                        GradientDrawable bubbleBg=glass(selected?0xFF485A82:(own?0xDD51417C:0xDD252B43),selected?0xFF514477:(own?0xCC342E55:0xCC1B2236),18);
                        if(selected)bubbleBg.setStroke(dp(2),ACID);
                        bubble.setBackground(bubbleBg);
                        bubble.setTag(Boolean.valueOf(own));
                        LinearLayout.LayoutParams bubbleParams=new LinearLayout.LayoutParams(
                                (int)(getResources().getDisplayMetrics().widthPixels*.82f),-2);
                        row.addView(bubble,bubbleParams);
                        add(bubble,label(own?tx("Ты","You"):tx("Собеседник","Contact"),10,own?ACID:CYAN,true),0);
                        TextView text=label(item.optString("text",""),14,WHITE,false);
                        text.setLineSpacing(dp(2),1f);
                        add(bubble,text,4);
                        View.OnClickListener click=v->{if(messageSelectionMode)toggleMessageSelection(messageId);};
                        View.OnLongClickListener longClick=v->{if(!messageSelectionMode){messageSelectionMode=true;selectedMessageIds.clear();}toggleMessageSelection(messageId);return true;};
                        row.setOnClickListener(click);bubble.setOnClickListener(click);
                        row.setOnLongClickListener(longClick);bubble.setOnLongClickListener(longClick);
                    }
                    updateMessageSelectionUi();
                    statusLine.setText("Сообщений: "+visible.size()+
                            (lockedCount>0?" · недоступно на этом устройстве: "+lockedCount:"")+
                            " · расшифрованный текст хранится только локально");
                            if(conversationMessageScroll!=null && !messageSelectionMode)
                        conversationMessageScroll.post(()->conversationMessageScroll.fullScroll(View.FOCUS_DOWN));
                });
            }catch(Exception e){
                runOnUiThread(()->{
                    if(!"conversation".equals(currentScreen)||!conversationId.equals(activeConversationId))return;
                    statusLine.setText(message(e));
                    if(isUnauthorized(e))handleSessionFailure(e);
                });
            }
        });
    }

    /**
     * Downloads a peer profile and decrypts its avatar key envelope for this
     * installation. Sender identity must match a previously pinned device.
     */
    private Bitmap loadPeerAvatar(String ownerId,String conversationId,String myId,
                                  List<PreKeyApiClient.DeviceBundle> ownerDevices,
                                  String token) throws Exception {
        String ownDeviceId=stableDeviceId();
        JSONObject profile=request("GET","/v1/users/"+ownerId+"/profile?deviceId="+ownDeviceId,
                null,token);
        String ciphertext=profile.optString("avatarCiphertext","");
        String encodedEnvelope=profile.optString("avatarKeyEnvelope","");
        int version=profile.optInt("avatarVersion",0);
        if(ciphertext.isEmpty()||encodedEnvelope.isEmpty()||version<=0)return null;
        JSONObject envelope=new JSONObject(encodedEnvelope);
        String senderDeviceId=envelope.optString("senderDeviceId","");
        String prekeyId=envelope.optString("recipientPreKeyId","");
        String pinned=prefs.getString(trustedDevicePrefKey(ownerId,senderDeviceId),"");
        byte[] senderIdentity=loadTrustedIdentityPublicKey(ownerId,senderDeviceId);
        if(senderIdentity==null){
            for(PreKeyApiClient.DeviceBundle candidate:ownerDevices){
                if(ownerId.equals(candidate.accountId)&&candidate.deviceId.equals(senderDeviceId)&&
                        pinned.equals(candidate.identityFingerprint)&&
                        pinned.equals(DeviceIdentity.fingerprint(candidate.getIdentityPublicKey()))){
                    senderIdentity=candidate.getIdentityPublicKey();
                    prefs.edit().putString(trustedIdentityPrefKey(ownerId,senderDeviceId),
                            Base64.encodeToString(senderIdentity,Base64.NO_WRAP)).apply();
                    break;
                }
            }
        }
        if(senderIdentity==null||pinned.isEmpty())return null;
        LocalPreKeyStore.StoredPreKey local=LocalPreKeyStore.loadExisting(
                this,myId,ownDeviceId,prekeyId);
        String aadConversation="KCH-AVATAR-KEY-"+ownerId+"-"+version;
        String encodedKey=KchMessageEnvelope.decrypt(envelope,aadConversation,
                ownerId,senderDeviceId,myId,ownDeviceId,prekeyId,
                local.keyPair.getPrivate(),senderIdentity);
        byte[] contentKey;
        try{contentKey=Base64.decode(encodedKey,Base64.NO_WRAP);}
        catch(IllegalArgumentException e){throw new GeneralSecurityException("Avatar key encoding is invalid",e);}
        if(contentKey.length!=32)throw new GeneralSecurityException("Avatar content key has an invalid size");
        try{
            byte[] imageBytes=EncryptedBlob.decrypt(ciphertext,contentKey,avatarContext(ownerId));
            return BitmapFactory.decodeByteArray(imageBytes,0,imageBytes.length);
        }finally{
            java.util.Arrays.fill(contentKey,(byte)0);
        }
    }

    /**
     * Shares the current avatar content key only with devices whose identity
     * fingerprints were independently pinned by this user. The server receives
     * only a signed, recipient-specific encrypted envelope.
     */
    private void shareAvatarKeyWithDevices(String ownerId,String conversationId,
                                           List<PreKeyApiClient.DeviceBundle> devices,
                                           String token) throws Exception {
        JSONObject profile=request("GET","/v1/me",null,token);
        String avatarCiphertext=profile.optString("avatarCiphertext","");
        int avatarVersion=profile.optInt("avatarVersion",0);
        if(avatarCiphertext.isEmpty()||avatarVersion<=0)return;
        byte[] contentKey=loadAvatarContentKey(ownerId,avatarVersion);
        if(contentKey==null||contentKey.length!=32)return;
        String ownDeviceId=stableDeviceId();
        try{
            String aadConversation="KCH-AVATAR-KEY-"+ownerId+"-"+avatarVersion;
            for(PreKeyApiClient.DeviceBundle device:devices){
                String pinned=prefs.getString(trustedDevicePrefKey(device.accountId,device.deviceId),"");
                if(pinned.isEmpty()||!pinned.equals(device.identityFingerprint))continue;
                PreKeyApiClient.TrustedDeviceBundle trusted=device.verifyAndTrust(
                        pinned,System.currentTimeMillis()/1000L);
                if(trusted==null)continue;
                SignedPreKeyBundle prekey=trusted.getSignedPreKey();
                JSONObject envelope=KchMessageEnvelope.encrypt(
                        Base64.encodeToString(contentKey,Base64.NO_WRAP),
                        aadConversation,ownerId,ownDeviceId,
                        device.accountId,device.deviceId,prekey.keyId,
                        prekey.getPublicKeyEncoded());
                JSONObject body=new JSONObject();
                body.put("avatarVersion",avatarVersion);
                body.put("envelopeCiphertext",envelope.toString());
                request("POST","/v1/me/avatar-keys/"+device.accountId+"/"+device.deviceId,
                        body,token);
            }
        }finally{
            java.util.Arrays.fill(contentKey,(byte)0);
        }
    }

    private void showSelfChat(String id) {
        if(id==null||id.isEmpty()){showStatus("Не удалось открыть Избранное.");return;}
        activeSelfConversationId=id;
        currentScreen="self_chat";
        base("");
        LinearLayout top=new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        add(root,top,3);
        Button back=button("‹",PANEL2,WHITE);
        top.addView(back,new LinearLayout.LayoutParams(dp(44),dp(44)));
        back.setOnClickListener(v->{activeSelfConversationId="";selfMessageList=null;selfMessageScroll=null;selfMessageInput=null;selfChatStatus=null;renderHome();});
        LinearLayout titleColumn=new LinearLayout(this);
        titleColumn.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams titleParams=new LinearLayout.LayoutParams(0,-2,1);
        titleParams.leftMargin=dp(10);
        top.addView(titleColumn,titleParams);
        titleColumn.addView(label("Избранное",18,WHITE,true));
        add(titleColumn,label("Личное пространство · только ты",10,MUTED,false),2);
        Button refresh=button("↻",PANEL2,CYAN);
        LinearLayout.LayoutParams refreshParams=new LinearLayout.LayoutParams(dp(44),dp(44));
        refreshParams.leftMargin=dp(5);
        top.addView(refresh,refreshParams);
        refresh.setOnClickListener(v->loadSelfMessages());

        LinearLayout info=panel();
        info.setOrientation(LinearLayout.HORIZONTAL);
        info.setGravity(Gravity.CENTER_VERTICAL);
        info.setPadding(dp(12),dp(9),dp(12),dp(9));
        add(root,info,7);
        TextView bookmark=label("▣",18,ACID,true);
        info.addView(bookmark,new LinearLayout.LayoutParams(dp(30),dp(30)));
        LinearLayout infoText=new LinearLayout(this);
        infoText.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams infoParams=new LinearLayout.LayoutParams(0,-2,1);
        infoParams.leftMargin=dp(8);
        info.addView(infoText,infoParams);
        infoText.addView(label("Сохраняй сюда важное",12,WHITE,true));
        add(infoText,label("Заметки и файлы доступны только в твоём аккаунте.",10,MUTED,false),2);

        selfChatStatus=label("Загружаем сохранённые сообщения…",10,MUTED,false);
        selfChatStatus.setGravity(Gravity.CENTER);
        add(root,selfChatStatus,5);
        selfMessageScroll=new ScrollView(this);
        selfMessageScroll.setFillViewport(true);
        selfMessageList=new LinearLayout(this);
        selfMessageList.setOrientation(LinearLayout.VERTICAL);
        selfMessageList.setPadding(dp(3),dp(6),dp(3),dp(8));
        selfMessageScroll.addView(selfMessageList,new ScrollView.LayoutParams(-1,-2));
        root.addView(selfMessageScroll,new LinearLayout.LayoutParams(-1,0,1));

        LinearLayout composer=new LinearLayout(this);
        composer.setOrientation(LinearLayout.HORIZONTAL);
        composer.setGravity(Gravity.CENTER_VERTICAL);
        composer.setPadding(dp(7),dp(6),dp(7),dp(6));
        composer.setBackground(glass(0xDD242942,0xCC302B52,22));
        add(root,composer,7);
        selfMessageInput=field("Сообщение",false);
        composer.addView(selfMessageInput,new LinearLayout.LayoutParams(0,dp(48),1));
        Button send=button("➤",PURPLE,WHITE);
        LinearLayout.LayoutParams sendParams=new LinearLayout.LayoutParams(dp(52),dp(48));
        sendParams.leftMargin=dp(6);
        composer.addView(send,sendParams);
        send.setOnClickListener(v->sendSelfMessage());
        selfMessageInput.setOnEditorActionListener((v,action,event)->{sendSelfMessage();return true;});
        footer();
        loadSelfMessages();
    }

    private byte[] selfMessageAad(String conversationId) {
        return ("KCH-SELF-CHAT-LOCAL-V1:"+conversationId).getBytes(StandardCharsets.UTF_8);
    }

    private void loadSelfMessages() {
        if(selfMessagesLoading||activeSelfConversationId.isEmpty())return;
        selfMessagesLoading=true;
        if(selfChatStatus!=null)selfChatStatus.setText("Обновляем историю…");
        final String conversationId=activeSelfConversationId;
        io.execute(()->{
            try {
                JSONObject response=request("GET","/v1/conversations/"+conversationId+"/messages",null,sessionToken());
                JSONArray messages=response.optJSONArray("messages");
                runOnUiThread(()->{
                    selfMessagesLoading=false;
                    if(!"self_chat".equals(currentScreen)||!conversationId.equals(activeSelfConversationId))return;
                    renderSelfMessages(messages==null?new JSONArray():messages);
                });
            } catch(Exception e) {
                runOnUiThread(()->{
                    selfMessagesLoading=false;
                    if(selfChatStatus!=null)selfChatStatus.setText(message(e));
                    if(isUnauthorized(e))handleSessionFailure(e);
                });
            }
        });
    }

    private void renderSelfMessages(JSONArray messages) {
        if(selfMessageList==null)return;
        selfMessageList.removeAllViews();
        int shown=0;
        for(int i=0;i<messages.length();i++) {
            JSONObject item=messages.optJSONObject(i);if(item==null)continue;
            String encoded=item.optString("ciphertext","");
            String plain;
            try { plain=Aes256Gcm.decrypt(encoded,selfMessageAad(activeSelfConversationId)); }
            catch(Exception e) { plain="Не удалось расшифровать сообщение на этом устройстве."; }
            LinearLayout row=new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.RIGHT|Gravity.CENTER_VERTICAL);
            add(selfMessageList,row,4);
            LinearLayout bubble=new LinearLayout(this);
            bubble.setOrientation(LinearLayout.VERTICAL);
            bubble.setPadding(dp(13),dp(9),dp(13),dp(7));
            bubble.setBackground(glass(0xDD51417C,0xCC342E55,18));
            LinearLayout.LayoutParams bubbleParams=new LinearLayout.LayoutParams(-2,-2);
            bubbleParams.width=Math.min(getResources().getDisplayMetrics().widthPixels-dp(82),dp(310));
            row.addView(bubble,bubbleParams);
            add(bubble,label(plain,14,WHITE,false),0);
            long created=item.optLong("created_at",item.optLong("createdAt",0));
            String time=created>0?new java.text.SimpleDateFormat("HH:mm",java.util.Locale.getDefault()).format(new java.util.Date(created<1000000000000L?created*1000L:created)):"";
            TextView meta=label(time,9,0xFFBDB0E7,false);
            meta.setGravity(Gravity.RIGHT);
            add(bubble,meta,3);
            shown++;
        }
        if(shown==0) {
            LinearLayout empty=new LinearLayout(this);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(24),dp(30),dp(24),dp(30));
            add(selfMessageList,empty,20);
            add(empty,label("Избранное",18,WHITE,true),0);
            add(empty,label("Пересылай сюда сообщения и сохраняй заметки. Они останутся в твоём личном пространстве.",12,MUTED,false),6);
            if(selfChatStatus!=null)selfChatStatus.setText("");
        } else if(selfChatStatus!=null) selfChatStatus.setText("");
        if(selfMessageScroll!=null)selfMessageScroll.post(()->selfMessageScroll.fullScroll(View.FOCUS_DOWN));
    }

    private void sendSelfMessage() {
        if(selfMessageInput==null||activeSelfConversationId.isEmpty())return;
        String plain=selfMessageInput.getText().toString().trim();
        if(plain.isEmpty())return;
        if(plain.getBytes(StandardCharsets.UTF_8).length>8192) {
            if(selfChatStatus!=null)selfChatStatus.setText("Сообщение слишком длинное. Максимум 8192 байта.");
            return;
        }
        final String conversationId=activeSelfConversationId;
        selfMessageInput.setEnabled(false);
        io.execute(()->{
            try {
                String encrypted=Aes256Gcm.encrypt(plain,selfMessageAad(conversationId));
                JSONObject body=new JSONObject();body.put("ciphertext",encrypted);
                body.put("clientMessageId",UUID.randomUUID().toString());
                request("POST","/v1/conversations/"+conversationId+"/messages",body,sessionToken());
                runOnUiThread(()->{
                    if(selfMessageInput!=null) {selfMessageInput.setText("");selfMessageInput.setEnabled(true);}
                    loadSelfMessages();
                });
            } catch(Exception e) {
                runOnUiThread(()->{
                    if(selfMessageInput!=null)selfMessageInput.setEnabled(true);
                    if(selfChatStatus!=null)selfChatStatus.setText(message(e));
                    if(isUnauthorized(e))handleSessionFailure(e);
                });
            }
        });
    }

    private boolean accountOpenedFromSettings=false;
    private boolean settingsSubpage=false;

    private void showSettings() {
        currentScreen="settings";
        settingsSubpage=false;
        base("НАСТРОЙКИ");
        LinearLayout panel=panel();
        add(root,panel,8);
        add(panel,label("РАЗДЕЛЫ",10,ACID,true),2);
        add(panel,label("Настрой всё в одном месте.",17,WHITE,true),8);

        settingsItem(panel,"МОЙ ПРОФИЛЬ","Аватар, юзернейм и отображаемое имя",()->{
            accountOpenedFromSettings=true;
            io.execute(()->{
                try{myProfile=request("GET","/v1/me",null,sessionToken());}
                catch(Exception ignored){}
                runOnUiThread(this::showAccount);
            });
        });
        settingsItem(panel,"ПРОВЕРКА","Ключ устройства, подписи и локальное хранение",this::showChecks);
        settingsItem(panel,"ТЕМЫ И ЯЗЫКИ","Оформление и язык приложения",this::showAppearance);
        settingsItem(panel,"ЗВОНКИ","Аудио и видео",()->showCallPreparation(false));
        settingsItem(panel,"ПЛАГИНЫ","Управление расширениями K.C.H.",this::showPluginsInfo);
        settingsItem(panel,"УВЕДОМЛЕНИЯ","Настройки оповещений",()->showSettingsInfo(
                "УВЕДОМЛЕНИЯ","Раздел подготовлен. Управление уведомлениями добавим вместе с поддержкой уведомлений на сервере."));
        settingsItem(panel,"ПРИВАТНОСТЬ","Сессии и параметры конфиденциальности",()->showSettingsInfo(
                "ПРИВАТНОСТЬ","Здесь появятся управление активными устройствами и дополнительные параметры приватности. История переписки не хранится в облачной резервной копии."));
        settingsItem(panel,"О ПРИЛОЖЕНИИ","Версия, состав и состояние проекта",this::showAbout);

        Button logout=button("ВЫЙТИ ИЗ АККАУНТА",0xFF6B344A,WHITE);
        add(panel,logout,18);
        logout.setOnClickListener(v->logoutAccount());
        Button back=button("НАЗАД К ЧАТАМ",PANEL2,WHITE);
        add(panel,back,10);
        back.setOnClickListener(v->renderHome());
        footer();
    }

    private void settingsItem(LinearLayout parent,String title,String description,Runnable action) {
        LinearLayout item=panel();
        add(parent,item,9);
        item.setPadding(dp(14),dp(12),dp(14),dp(12));
        TextView heading=label(title,13,WHITE,true);
        item.addView(heading);
        TextView detail=label(description,11,MUTED,false);
        add(item,detail,4);
        item.setOnClickListener(v->action.run());
        item.setFocusable(true);
        item.setClickable(true);
    }

    private void showPluginsInfo() {
        currentScreen="settings";
        settingsSubpage=true;
        base(tx("ПЛАГИНЫ","PLUGINS"));
        LinearLayout card=panel();add(root,card,8);
        add(card,label(tx("РАСШИРЕНИЯ K.C.H.","K.C.H. EXTENSIONS"),10,ACID,true),3);
        add(card,label(tx("Менеджер плагинов","Plugin manager"),20,WHITE,true),7);
        add(card,label(tx("Загружай пакеты расширений .kchplugin. Текущая версия поддерживает декларативные плагины с HTTPS-действиями, без запуска стороннего исполняемого кода и доступа к ключам E2EE.","Import .kchplugin extension packages. This version supports declarative plugins with HTTPS actions only. It does not execute third-party code or expose E2EE keys."),12,MUTED,false),10);
        Button install=button(tx("ЗАГРУЗИТЬ ПЛАГИН","IMPORT PLUGIN"),PURPLE,WHITE);
        add(card,install,8);
        install.setOnClickListener(v->{
            Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT);
            pick.setType("application/json");
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(pick,PICK_PLUGIN);
        });
        JSONArray plugins;
        try{plugins=new JSONArray(prefs.getString("plugins_json","[]"));}catch(Exception e){plugins=new JSONArray();}
        add(card,label(tx("УСТАНОВЛЕНО: ","INSTALLED: ")+plugins.length(),10,ACID,true),12);
        for(int i=0;i<plugins.length();i++){
            JSONObject plugin=plugins.optJSONObject(i);if(plugin==null)continue;
            LinearLayout item=panel();add(card,item,7);
            add(item,label(plugin.optString("name","Plugin"),15,WHITE,true),2);
            add(item,label(plugin.optString("pluginVersion","1.0")+" · "+plugin.optString("description",""),11,MUTED,false),5);
            JSONArray actions=plugin.optJSONArray("actions");
            if(actions!=null)for(int j=0;j<actions.length();j++){
                JSONObject action=actions.optJSONObject(j);if(action==null)continue;
                String url=action.optString("url","");
                String actionLabel=action.optString("label",tx("ОТКРЫТЬ","OPEN"));
                Button open=button(actionLabel,PANEL2,CYAN);add(item,open,5);
                open.setOnClickListener(v->{
                    try{
                        android.net.Uri uri=android.net.Uri.parse(url);
                        if(!"https".equalsIgnoreCase(uri.getScheme())||uri.getHost()==null)
                            throw new IllegalArgumentException("Only HTTPS plugin actions are allowed");
                        startActivity(new Intent(Intent.ACTION_VIEW,uri));
                    }catch(Exception e){android.widget.Toast.makeText(this,tx("Не удалось открыть действие плагина.","Could not open plugin action."),android.widget.Toast.LENGTH_SHORT).show();}
                });
            }
            Button remove=button(tx("УДАЛИТЬ ПЛАГИН","REMOVE PLUGIN"),0xFF6B344A,WHITE);add(item,remove,5);
            final String pluginId=plugin.optString("id","");
            remove.setOnClickListener(v->removePlugin(pluginId));
        }
        Button back=button(tx("НАЗАД К НАСТРОЙКАМ","BACK TO SETTINGS"),PANEL2,WHITE);
        add(card,back,12);back.setOnClickListener(v->showSettings());
        footer();
    }

    private void removePlugin(String pluginId) {
        try{
            JSONArray current=new JSONArray(prefs.getString("plugins_json","[]"));
            JSONArray next=new JSONArray();
            for(int i=0;i<current.length();i++){
                JSONObject item=current.optJSONObject(i);
                if(item!=null&&!pluginId.equals(item.optString("id","")))next.put(item);
            }
            prefs.edit().putString("plugins_json",next.toString()).apply();
        }catch(Exception ignored){}
        showPluginsInfo();
    }

    private void installPluginPackage(android.net.Uri uri) {
        try(InputStream in=getContentResolver().openInputStream(uri)){
            byte[] bytes=readLimited(in,64*1024);
            JSONObject plugin=new JSONObject(new String(bytes,StandardCharsets.UTF_8));
            if(!"kch-plugin".equals(plugin.optString("format",""))||plugin.optInt("formatVersion",0)!=1)
                throw new GeneralSecurityException("Unsupported KCH plugin format");
            String id=plugin.optString("id","");
            String name=plugin.optString("name","").trim();
            String version=plugin.optString("pluginVersion","1.0");
            String description=plugin.optString("description","");
            if(!id.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{2,63}")||name.isEmpty()||name.length()>48||
                    version.length()>24||description.length()>240)
                throw new GeneralSecurityException("Plugin metadata is invalid");
            JSONArray actions=plugin.optJSONArray("actions");
            if(actions==null||actions.length()>8)throw new GeneralSecurityException("Plugin actions are invalid");
            JSONArray cleanActions=new JSONArray();
            for(int i=0;i<actions.length();i++){
                JSONObject action=actions.optJSONObject(i);
                if(action==null)throw new GeneralSecurityException("Invalid plugin action");
                String label=action.optString("label","").trim();
                String url=action.optString("url","");
                android.net.Uri parsed=android.net.Uri.parse(url);
                if(label.isEmpty()||label.length()>32||!"https".equalsIgnoreCase(parsed.getScheme())||parsed.getHost()==null)
                    throw new GeneralSecurityException("Plugin action must use a valid HTTPS URL and short label");
                JSONObject clean=new JSONObject();clean.put("label",label);clean.put("url",parsed.toString());cleanActions.put(clean);
            }
            JSONObject clean=new JSONObject();
            clean.put("format","kch-plugin");clean.put("formatVersion",1);clean.put("id",id);
            clean.put("name",name);clean.put("pluginVersion",version);clean.put("description",description);
            clean.put("actions",cleanActions);
            JSONArray current=new JSONArray(prefs.getString("plugins_json","[]"));
            JSONArray next=new JSONArray();boolean replaced=false;
            for(int i=0;i<current.length();i++){
                JSONObject old=current.optJSONObject(i);
                if(old==null)continue;
                if(id.equals(old.optString("id",""))){if(!replaced){next.put(clean);replaced=true;}}
                else next.put(old);
            }
            if(!replaced)next.put(clean);
            prefs.edit().putString("plugins_json",next.toString()).apply();
            android.widget.Toast.makeText(this,tx("Плагин загружен.","Plugin imported."),android.widget.Toast.LENGTH_SHORT).show();
            showPluginsInfo();
        }catch(Exception e){
            android.widget.Toast.makeText(this,tx("Не удалось загрузить плагин: ","Plugin import failed: ")+message(e),android.widget.Toast.LENGTH_LONG).show();
        }
    }

    private void showAppearance() {
        currentScreen="settings";
        settingsSubpage=true;
        base("ТЕМЫ И ЯЗЫКИ");
        LinearLayout card=panel();
        add(root,card,8);
        add(card,label("ТЕМА",10,ACID,true),2);
        add(card,label("Тёмная тема K.C.H.",17,WHITE,true),7);
        add(card,label("Чёрно-фиолетовая палитра с кислотно-зелёными акцентами и стеклянными элементами.",12,MUTED,false),5);
        add(card,label("Сейчас доступна одна тема. Переключение оформления добавим отдельно, чтобы не показывать неработающие переключатели.",11,MUTED,false),10);
        add(card,label("ЭФФЕКТЫ",10,ACID,true),16);
        boolean snowEnabled=prefs.getBoolean("snow_enabled",true);
        add(card,label("Снег поверх интерфейса",14,WHITE,true),6);
        add(card,label("Плавная непрерывная анимация. Отключение сохраняется между запусками.",11,MUTED,false),4);
        Button snowToggle=button(snowEnabled?"ВЫКЛЮЧИТЬ СНЕГ":"ВКЛЮЧИТЬ СНЕГ",PURPLE,WHITE);add(card,snowToggle,8);
        snowToggle.setOnClickListener(v->{prefs.edit().putBoolean("snow_enabled",!snowEnabled).apply();showAppearance();});
        add(card,label("ЯЗЫК / LANGUAGE",10,ACID,true),16);
        add(card,label(isEnglish()?"English":"Русский",17,WHITE,true),7);
        add(card,label("Выбери язык интерфейса.",12,MUTED,false),5);
        Button russian=button("РУССКИЙ",prefs.getBoolean("language_en",false)?PANEL2:PURPLE,WHITE);
        add(card,russian,7);
        russian.setOnClickListener(v->{prefs.edit().putBoolean("language_en",false).apply();showAppearance();});
        Button english=button("ENGLISH",prefs.getBoolean("language_en",false)?PURPLE:PANEL2,WHITE);
        add(card,english,7);
        english.setOnClickListener(v->{prefs.edit().putBoolean("language_en",true).apply();showAppearance();});
        Button back=button("НАЗАД К НАСТРОЙКАМ",PANEL2,WHITE);
        add(card,back,18);
        back.setOnClickListener(v->showSettings());
        footer();
    }

    private void showSnowSettings() {
        currentScreen="settings";
        settingsSubpage=true;
        base("СНЕЖНАЯ АНИМАЦИЯ");
        LinearLayout card=panel();add(root,card,8);
        boolean enabled=prefs.getBoolean("snow_enabled",true);
        add(card,label("Снег поверх интерфейса",17,WHITE,true),4);
        add(card,label("Небольшие полупрозрачные снежинки. Анимация работает только пока открыт экран приложения.",12,MUTED,false),8);
        Button toggle=button(enabled?"ВЫКЛЮЧИТЬ СНЕГ":"ВКЛЮЧИТЬ СНЕГ",PURPLE,WHITE);
        add(card,toggle,14);
        toggle.setOnClickListener(v->{
            prefs.edit().putBoolean("snow_enabled",!enabled).apply();
            showSnowSettings();
        });
        Button back=button("НАЗАД К НАСТРОЙКАМ",PANEL2,WHITE);add(card,back,10);
        back.setOnClickListener(v->showSettings());
        footer();
    }

    private void showSettingsInfo(String title,String description) {
        currentScreen="settings";
        settingsSubpage=true;
        base(title);
        LinearLayout card=panel();
        add(root,card,8);
        add(card,label(description,13,MUTED,false),4);
        Button back=button("НАЗАД К НАСТРОЙКАМ",PANEL2,WHITE);
        add(card,back,16);
        back.setOnClickListener(v->showSettings());
        footer();
    }

    private void showAbout() {
        currentScreen="settings";
        settingsSubpage=true;
        base("О ПРИЛОЖЕНИИ");
        LinearLayout card=panel();
        add(root,card,8);
        add(card,label("K.C.H. — Kach0ta's Communication Hideout",16,WHITE,true),2);
        add(card,label("Версия "+appVersion()+" · Foundation",13,ACID,true),8);
        add(card,label("В этой версии: профиль и аватар, выход из аккаунта, фиксированный префикс юзернейма, регистрация устройства, локальное хранение подписанных prekey и публикация prekey API.",12,MUTED,false),8);
        add(card,label("Проект продолжает развиваться. Полный обмен E2EE-сессиями и ratchet ещё не завершены.",11,MUTED,false),8);
        Button back=button("НАЗАД К НАСТРОЙКАМ",PANEL2,WHITE);
        add(card,back,18);
        back.setOnClickListener(v->showSettings());
        footer();
    }

    private void showChecks() {
        currentScreen="settings";
        settingsSubpage=true;
        base("ПРОВЕРКА УСТРОЙСТВА");
        LinearLayout panel=panel();add(root,panel,8);
        add(panel,label("КРИПТОГРАФИЯ УСТРОЙСТВА",10,ACID,true),14);
        add(panel,label("Локальная проверка Android Keystore. Никакие ключи не отправляются на сервер.",11,MUTED,false),5);
        Button identityCheck=button("ПРОВЕРИТЬ КЛЮЧ УСТРОЙСТВА",PANEL2,WHITE);
        add(panel,identityCheck,10);
        TextView identityStatus=label("Проверка ещё не запускалась.",11,MUTED,false);
        add(panel,identityStatus,8);
        identityCheck.setOnClickListener(v->{
            identityCheck.setEnabled(false);
            identityStatus.setText("Проверяем Android Keystore…");
            io.execute(()->{
                String result;
                try{
                    byte[] publicKey=DeviceIdentity.getOrCreatePublicKey();
                    byte[] reloadedPublicKey=DeviceIdentity.getOrCreatePublicKey();
                    if(!java.security.MessageDigest.isEqual(publicKey,reloadedPublicKey))
                        throw new GeneralSecurityException("Device identity changed between reads");

                    byte[] challenge="KCH-DEVICE-IDENTITY-SELF-TEST-V1".getBytes(StandardCharsets.UTF_8);
                    byte[] signature=DeviceIdentity.sign("SELF-TEST",challenge);
                    boolean valid=DeviceIdentity.verify(publicKey,"SELF-TEST",challenge,signature);

                    byte[] alteredChallenge=challenge.clone();
                    alteredChallenge[alteredChallenge.length-1]^=1;
                    boolean alteredAccepted=DeviceIdentity.verify(
                            publicKey,"SELF-TEST",alteredChallenge,signature);

                    if(!valid||alteredAccepted)
                        throw new GeneralSecurityException("Signature self-test failed");
                    result="УСПЕШНО: ключ создан и повторно прочитан; подпись создана и проверена; подпись для изменённых данных отклонена. Отпечаток SHA-256: "+DeviceIdentity.fingerprint(publicKey);
                }catch(Exception e){
                    result="ОШИБКА ПРОВЕРКИ: "+message(e);
                }
                final String report=result;
                runOnUiThread(()->{
                    identityStatus.setText(report);
                    identityCheck.setEnabled(true);
                });
            });
        });

        Button prekeyCheck=button("ПРОВЕРИТЬ ПОДПИСЬ PREKEY",PANEL2,WHITE);
        add(panel,prekeyCheck,8);
        TextView prekeyStatus=label("Проверка предварительного ключа ещё не запускалась.",11,MUTED,false);
        add(panel,prekeyStatus,8);
        prekeyCheck.setOnClickListener(v->{
            prekeyCheck.setEnabled(false);
            prekeyStatus.setText("Проверяем подпись предварительного ключа…");
            io.execute(()->{
                String report;
                try{
                    byte[] trustedIdentity=DeviceIdentity.getOrCreatePublicKey();
                    java.security.KeyPair prekey=CryptoPrimitives.newEphemeralKeyPair();
                    long now=System.currentTimeMillis()/1000L;
                    SignedPreKeyBundle bundle=SignedPreKeyBundle.create(
                            "local-account","local-device","spk-self-test-1",
                            now+3600L,prekey.getPublic());
                    boolean valid=bundle.verify(trustedIdentity,now);

                    byte[] changedTranscript=SignedPreKeyBundle.canonicalPayload(
                            bundle.accountId,bundle.deviceId,"spk-substituted",
                            bundle.expiresAtEpochSeconds,bundle.getPublicKeyEncoded());
                    boolean changedAccepted=DeviceIdentity.verify(
                            trustedIdentity,"SIGNED-PREKEY-V1",
                            changedTranscript,bundle.getSignature());

                    java.security.KeyPair attacker=CryptoPrimitives.newEphemeralKeyPair();
                    byte[] attackerIdentity=CryptoPrimitives.encodePublicKey(attacker.getPublic());
                    boolean wrongIdentityAccepted=bundle.verify(attackerIdentity,now);
                    boolean expiredAccepted=bundle.verify(trustedIdentity,now+7200L);

                    if(!valid||changedAccepted||wrongIdentityAccepted||expiredAccepted)
                        throw new GeneralSecurityException("Signed prekey self-test failed");
                    report="УСПЕШНО: подпись верна; подмена ID ключа отклонена; чужая identity отклонена; просроченный bundle отклонён.";
                }catch(Exception e){
                    report="ОШИБКА ПРОВЕРКИ PREKEY: "+message(e);
                }
                final String result=report;
                runOnUiThread(()->{
                    prekeyStatus.setText(result);
                    prekeyCheck.setEnabled(true);
                });
            });
        });

        Button storageCheck=button("ПРОВЕРИТЬ ХРАНЕНИЕ PREKEY",PANEL2,WHITE);
        add(panel,storageCheck,8);
        TextView storageStatus=label("Проверка локального хранения ещё не запускалась.",11,MUTED,false);
        add(panel,storageStatus,8);
        storageCheck.setOnClickListener(v->{
            storageCheck.setEnabled(false);
            storageStatus.setText("Проверяем зашифрованное хранилище…");
            io.execute(()->{
                String report;
                try{
                    long expiry=4102444800L;
                    LocalPreKeyStore.StoredPreKey first=LocalPreKeyStore.getOrCreate(
                            this,"local-account","local-device",
                            "settings-self-test-v1",expiry);
                    LocalPreKeyStore.StoredPreKey second=LocalPreKeyStore.getOrCreate(
                            this,"local-account","local-device",
                            "settings-self-test-v1",expiry);
                    byte[] firstPublic=CryptoPrimitives.encodePublicKey(first.keyPair.getPublic());
                    byte[] secondPublic=CryptoPrimitives.encodePublicKey(second.keyPair.getPublic());
                    byte[] firstPrivate=first.keyPair.getPrivate().getEncoded();
                    byte[] secondPrivate=second.keyPair.getPrivate().getEncoded();
                    boolean samePublic=java.security.MessageDigest.isEqual(firstPublic,secondPublic);
                    boolean samePrivate=java.security.MessageDigest.isEqual(firstPrivate,secondPrivate);
                    boolean signed=second.bundle.verify(DeviceIdentity.getOrCreatePublicKey(),
                            System.currentTimeMillis()/1000L);
                    if(!samePublic||!samePrivate||!signed)
                        throw new GeneralSecurityException("Local prekey persistence check failed");
                    report="УСПЕШНО: приватный ключ восстановлен после повторного чтения; публичный ключ совпадает; подпись identity действительна. Приватный ключ хранится в зашифрованном виде локально.";
                }catch(Exception e){
                    report="ОШИБКА ХРАНЕНИЯ PREKEY: "+message(e);
                }
                final String result=report;
                runOnUiThread(()->{
                    storageStatus.setText(result);
                    storageCheck.setEnabled(true);
                });
            });
        });

        Button deviceRegistrationCheck=button("ПРОВЕРИТЬ ПОДПИСЬ РЕГИСТРАЦИИ УСТРОЙСТВА",PANEL2,WHITE);
        add(panel,deviceRegistrationCheck,8);
        TextView deviceRegistrationStatus=label("Проверка регистрации устройства ещё не запускалась.",11,MUTED,false);
        add(panel,deviceRegistrationStatus,8);
        deviceRegistrationCheck.setOnClickListener(v->{
            deviceRegistrationCheck.setEnabled(false);
            deviceRegistrationStatus.setText("Проверяем подпись регистрации устройства…");
            io.execute(()->{
                String report;
                try{
                    DeviceRegistrationProof proof=DeviceRegistrationProof.create(
                            "local-account","local-device");
                    boolean valid=proof.verify();
                    byte[] changed=DeviceRegistrationProof.canonicalPayload(
                            proof.getAccountId(),"substituted-device",
                            proof.getIdentityPublicKey());
                    boolean changedAccepted=DeviceIdentity.verify(
                            proof.getIdentityPublicKey(),"DEVICE-REGISTRATION-V1",
                            changed,proof.getSignature());
                    java.security.KeyPair other=CryptoPrimitives.newEphemeralKeyPair();
                    byte[] foreign=CryptoPrimitives.encodePublicKey(other.getPublic());
                    boolean foreignAccepted=proof.verifyAgainst(foreign);
                    if(!valid||changedAccepted||foreignAccepted)
                        throw new GeneralSecurityException("Device registration proof self-test failed");
                    report="УСПЕШНО: регистрационная подпись действительна; подмена ID устройства и чужой identity отклонены.";
                }catch(Exception e){
                    report="ОШИБКА РЕГИСТРАЦИИ УСТРОЙСТВА: "+message(e);
                }
                final String result=report;
                runOnUiThread(()->{
                    deviceRegistrationStatus.setText(result);
                    deviceRegistrationCheck.setEnabled(true);
                });
            });
        });

        Button oneTimeCheck=button("ПРОВЕРИТЬ ОДНОРАЗОВЫЕ PREKEY",PANEL2,WHITE);
        add(panel,oneTimeCheck,8);
        TextView oneTimeStatus=label("Пул одноразовых ключей ещё не проверялся.",11,MUTED,false);
        add(panel,oneTimeStatus,8);
        oneTimeCheck.setOnClickListener(v->{
            oneTimeCheck.setEnabled(false);
            oneTimeStatus.setText("Создаём и повторно загружаем одноразовый ключ…");
            io.execute(()->{
                String report;
                try{
                    String keyId="settings-otpk-self-test-v1";
                    LocalOneTimePreKeyStore.StoredOneTimePreKey first=
                            LocalOneTimePreKeyStore.getOrCreate(
                                    this,"local-account","local-device",keyId);
                    LocalOneTimePreKeyStore.StoredOneTimePreKey second=
                            LocalOneTimePreKeyStore.load(
                                    this,"local-account","local-device",keyId);
                    byte[] firstPublic=first.publicKeyEncoded;
                    byte[] secondPublic=second.publicKeyEncoded;
                    byte[] firstPrivate=first.keyPair.getPrivate().getEncoded();
                    byte[] secondPrivate=second.keyPair.getPrivate().getEncoded();
                    boolean samePublic=java.security.MessageDigest.isEqual(firstPublic,secondPublic);
                    boolean samePrivate=java.security.MessageDigest.isEqual(firstPrivate,secondPrivate);
                    byte[] transcript=OneTimePreKeyBundle.canonicalPayload(
                            second.accountId,second.deviceId,second.keyId,second.publicKeyEncoded);
                    boolean signed=DeviceIdentity.verify(DeviceIdentity.getOrCreatePublicKey(),
                            "ONE-TIME-PREKEY-V1",transcript,second.signature);
                    java.security.KeyPair other=CryptoPrimitives.newEphemeralKeyPair();
                    byte[] otherIdentity=CryptoPrimitives.encodePublicKey(other.getPublic());
                    boolean foreignAccepted=DeviceIdentity.verify(otherIdentity,
                            "ONE-TIME-PREKEY-V1",transcript,second.signature);
                    if(!samePublic||!samePrivate||!signed||foreignAccepted)
                        throw new GeneralSecurityException("One-time prekey self-test failed");
                    report="УСПЕШНО: одноразовый ключ сохранён и восстановлен; публичная и приватная части совпали; подпись identity действительна; чужая identity отклонена. Статус: "+second.status+". Ключ остаётся только на устройстве.";
                }catch(Exception e){
                    report="ОШИБКА ОДНОРАЗОВОГО PREKEY: "+message(e);
                }
                final String result=report;
                runOnUiThread(()->{
                    oneTimeStatus.setText(result);
                    oneTimeCheck.setEnabled(true);
                });
            });
        });

        Button envelopeCheck=button("ПРОВЕРИТЬ E2EE СООБЩЕНИЙ",PANEL2,WHITE);
        add(panel,envelopeCheck,8);
        TextView envelopeStatus=label("Проверка защищённого конверта ещё не запускалась.",11,MUTED,false);
        add(panel,envelopeStatus,8);
        envelopeCheck.setOnClickListener(v->{
            envelopeCheck.setEnabled(false);
            envelopeStatus.setText("Проверяем ECDH, подпись и целостность сообщения…");
            io.execute(()->{
                String report;
                try{report=KchMessageEnvelopeSelfTest.run();}
                catch(Exception e){report="ОШИБКА E2EE: "+message(e);}
                final String result=report;
                runOnUiThread(()->{
                    envelopeStatus.setText(result);
                    envelopeCheck.setEnabled(true);
                });
            });
        });

        Button back=button("НАЗАД К НАСТРОЙКАМ",PANEL2,WHITE);add(panel,back,18);back.setOnClickListener(v->showSettings());
        footer();
    }

    private void logoutAccount() {
        String token=sessionToken();
        if(token!=null) {
            io.execute(()->{
                try { request("POST","/v1/auth/logout",new JSONObject(),token); }
                catch(Exception ignored) {}
            });
        }
        prefs.edit().remove("token_enc").remove("token").remove("username")
                .remove("registered_device_account").apply();
        cachedChats=new JSONArray();
        chatsLoaded=false;chatsLoading=false;selectedChats.clear();chatSelectionMode=false;
        myProfile=new JSONObject();
        selectedTab="chats";
        showAuth();
    }


    private void showAccount() {
        currentScreen="account";
        base("МОЙ ПРОФИЛЬ");
        LinearLayout card=panel();add(root,card,8);
        ImageView avatar=new ImageView(this);
        avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avatar.setBackground(glass(0xCC604E91,0xCC32718B,60));
        avatar.setClipToOutline(true);
        LinearLayout.LayoutParams avp=new LinearLayout.LayoutParams(dp(104),dp(104));
        avp.gravity=Gravity.CENTER;card.addView(avatar,avp);
        String encoded=myProfile.optString("avatarCiphertext","");
        if(!encoded.isEmpty()){
            try{
                String accountId=myProfile.optString("id","");
                byte[] key=loadAvatarContentKey(accountId,myProfile.optInt("avatarVersion",0));
                if(key!=null){
                    byte[] bytes=EncryptedBlob.decrypt(encoded,key,avatarContext(accountId));
                    avatar.setImageBitmap(BitmapFactory.decodeByteArray(bytes,0,bytes.length));
                }
            }catch(Exception ignored){}
        }
        Button change=button("ИЗМЕНИТЬ ФОТО",PANEL2,WHITE);add(card,change,12);
        change.setOnClickListener(v->pickAvatar());
        add(card,label("Юзернейм",12,MUTED,true),18);
        EditText nick=field("",false);
        nick.setText(normalizeUsername(myProfile.optString("username",prefs.getString("username",""))));
        add(card,usernameField(nick,"Юзернейм"),6);
        add(card,label("Отображаемое имя",12,MUTED,true),12);
        EditText display=field("Как тебя видят другие",false);display.setText(myProfile.optString("displayName",prefs.getString("username","")));add(card,display,6);
        Button save=button("СОХРАНИТЬ ИЗМЕНЕНИЯ",PURPLE,WHITE);add(card,save,16);
        TextView info=label("Фото до 5 МБ. Юзернейм: 4–24 символа, английские буквы, цифры и _.",11,MUTED,false);add(card,info,10);
        save.setOnClickListener(v->{
            String n=normalizeUsername(nick.getText().toString());
            if(n.length()<4||n.length()>24||!n.matches("[A-Za-z0-9_]+")){info.setText("Проверь юзернейм: от 4 до 24 символов, только A–Z, 0–9 и _.");return;}
            JSONObject body=new JSONObject();
            try{body.put("username",n);body.put("displayName",display.getText().toString().trim());}catch(Exception ignored){}
            saveProfile(body,info);
        });
        Button back=button(accountOpenedFromSettings?"НАЗАД К НАСТРОЙКАМ":"НАЗАД К ЧАТАМ",PANEL2,WHITE);add(card,back,10);back.setOnClickListener(v->{if(accountOpenedFromSettings)showSettings();else renderHome();});
        footer();
    }

    private void pickAvatar() {
        Intent i=new Intent(Intent.ACTION_OPEN_DOCUMENT);i.setType("image/*");i.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(i,PICK_AVATAR);
    }

    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data) {
        if(requestCode==PICK_PLUGIN&&resultCode==RESULT_OK&&data!=null&&data.getData()!=null){
            installPluginPackage(data.getData());
            return;
        }
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode==PICK_AVATAR&&resultCode==RESULT_OK&&data!=null&&data.getData()!=null){
            io.execute(()->{
                try(InputStream in=getContentResolver().openInputStream(data.getData())){
                    byte[] bytes=readLimited(in,5*1024*1024);
                    String accountId=myProfile.optString("id","");
                    if(accountId.isEmpty()) throw new GeneralSecurityException("Profile account ID is missing");
                    byte[] contentKey=EncryptedBlob.newContentKey();
                    String ciphertext=EncryptedBlob.encrypt(bytes,contentKey,avatarContext(accountId));
                    String mime=getContentResolver().getType(data.getData());
                    if(!"image/jpeg".equals(mime)&&!"image/png".equals(mime)&&!"image/webp".equals(mime)) mime="image/jpeg";
                    int expectedVersion=myProfile.optInt("avatarVersion",0)+1;
                    String encodedContentKey=Base64.encodeToString(contentKey,Base64.NO_WRAP);
                    String sealedKey=Aes256Gcm.encrypt(encodedContentKey,
                            avatarKeyAad(accountId,expectedVersion));
                    if(!prefs.edit().putString("avatar_key."+accountId+"."+expectedVersion,sealedKey).commit())
                        throw new GeneralSecurityException("Unable to save the local avatar key.");
                    JSONObject body=new JSONObject();
                    body.put("avatarCiphertext",ciphertext);
                    body.put("avatarMime",mime);
                    JSONObject updated=request("POST","/v1/me/profile",body,sessionToken());
                    int returnedVersion=updated.optInt("avatarVersion",expectedVersion);
                    if(returnedVersion!=expectedVersion){
                        String corrected=Aes256Gcm.encrypt(encodedContentKey,avatarKeyAad(accountId,returnedVersion));
                        if(!prefs.edit().putString("avatar_key."+accountId+"."+returnedVersion,corrected).commit())
                            throw new GeneralSecurityException("Unable to save the updated avatar key.");
                    }
                    myProfile=updated;
                    runOnUiThread(this::showAccount);
                 }catch(Exception e){runOnUiThread(()->handleSessionFailure(e));}
            });
        }
    }

    private byte[] readLimited(InputStream in,int max)throws Exception {
        java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream();byte[] b=new byte[8192];int n,total=0;
        while((n=in.read(b))!=-1){total+=n;if(total>max)throw new Exception("avatar_too_large");out.write(b,0,n);}
        return out.toByteArray();
    }

    private void saveProfile(JSONObject body,TextView info) {
        io.execute(()->{try{
            JSONObject updated=request("POST","/v1/me/profile",body,sessionToken());myProfile=updated;
            String name=updated.optString("username",prefs.getString("username",""));
            prefs.edit().putString("username",name).apply();
            runOnUiThread(()->{info.setText("Профиль сохранён.");});
        }catch(Exception e){runOnUiThread(()->{if(isUnauthorized(e)){prefs.edit().remove("token_enc").remove("token").apply();showRegistration();}else info.setText(message(e));});}});
    }


    private String avatarContext(String accountId) {
        return "kch:avatar:"+accountId+":v1";
    }

    private byte[] avatarKeyAad(String accountId) {
        return ("KCH-LOCAL-AVATAR-KEY-V1:"+accountId).getBytes(StandardCharsets.UTF_8);
    }

    private byte[] avatarKeyAad(String accountId,int version) {
        return ("KCH-LOCAL-AVATAR-KEY-V2:"+accountId+":"+version).getBytes(StandardCharsets.UTF_8);
    }

    private byte[] loadAvatarContentKey(String accountId,int version) throws GeneralSecurityException {
        if(accountId==null||accountId.isEmpty()) return null;
        String sealed=version>0?prefs.getString("avatar_key."+accountId+"."+version,null):null;
        if(sealed!=null){
            String encoded=Aes256Gcm.decrypt(sealed,avatarKeyAad(accountId,version));
            byte[] key=Base64.decode(encoded,Base64.NO_WRAP);
            if(key.length!=32)throw new GeneralSecurityException("Invalid local avatar key");
            return key;
        }
        String legacy=prefs.getString("avatar_key."+accountId,null);
        if(legacy==null)return null;
        String encoded=Aes256Gcm.decrypt(legacy,avatarKeyAad(accountId));
        byte[] key=Base64.decode(encoded,Base64.NO_WRAP);
        if(key.length!=32)throw new GeneralSecurityException("Invalid legacy avatar key");
        return key;
    }

    private void openSelfChat() {
        showStatus("Открываем личное пространство…");
        io.execute(()->{try{
            JSONObject body=new JSONObject();body.put("kind","direct");body.put("self",true);
            JSONObject result=request("POST","/v1/conversations",body,sessionToken());
            String selfId=result.optString("id","");
            runOnUiThread(()->{
                boolean found=false;
                for(int i=0;i<cachedChats.length();i++){JSONObject item=cachedChats.optJSONObject(i);if(item!=null&&selfId.equals(item.optString("id","")))found=true;}
                if(!found&&!selfId.isEmpty())try{JSONObject saved=new JSONObject();saved.put("id",selfId);saved.put("kind","direct");saved.put("title","Избранное");saved.put("role","owner");cachedChats.put(saved);}catch(Exception ignored){}
                showSelfChat(selfId);
            });
        }catch(Exception e){runOnUiThread(()->{if(isUnauthorized(e)){prefs.edit().remove("token_enc").remove("token").apply();showRegistration();}else showStatus(message(e));});}});
    }

    private JSONObject request(String method,String path,JSONObject body,String token)throws Exception {
        HttpURLConnection c=(HttpURLConnection)new URL(API+path).openConnection();
        c.setRequestMethod(method);c.setConnectTimeout(5000);c.setReadTimeout(5000);
        c.setRequestProperty("Accept","application/json");
        if(token!=null)c.setRequestProperty("Authorization","Bearer "+token);
        if(body!=null){c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json; charset=utf-8");try(OutputStream o=c.getOutputStream()){o.write(body.toString().getBytes(StandardCharsets.UTF_8));}}
        int code;
        try { code=c.getResponseCode(); }
        catch(java.net.SocketTimeoutException timeout) { c.disconnect(); throw new Exception("server_sleeping",timeout); }
        if(code==502||code==503||code==504){c.disconnect();throw new Exception("server_sleeping");}
        InputStream in=code>=200&&code<300?c.getInputStream():c.getErrorStream();
        StringBuilder text=new StringBuilder();
        try(BufferedReader r=new BufferedReader(new InputStreamReader(in,StandardCharsets.UTF_8))){String line;while((line=r.readLine())!=null)text.append(line);}
        c.disconnect();JSONObject out=new JSONObject(text.toString());
        if(code==401 && token!=null) {
            prefs.edit().remove("token_enc").remove("token").apply();
            runOnUiThread(()->showRegistration());
            throw new Exception("session_expired");
        }
        if(code<200||code>=300)throw new Exception(out.optString("error","HTTP "+code));
        return out;
    }

    private String normalizeUsername(String value) {
        String result=value==null?"":value.trim();
        if(result.startsWith("@")) result=result.substring(1);
        return result;
    }

    private String validateCredentials(String n,String p){
        if(n.isEmpty())return "Введи юзернейм.";
        if(n.length()<4)return "Юзернейм слишком короткий. Нужно минимум 4 символа.";
        if(n.length()>24)return "Юзернейм слишком длинный. Максимум 24 символа.";
        if(!n.matches("[A-Za-z0-9_]+"))return "В юзернейме разрешены только английские буквы, цифры и _.";
        if(p.isEmpty())return "Введи пароль.";
        if(p.length()<6)return "Пароль слишком короткий. Нужно минимум 6 символов.";
        if(p.length()>8)return "Пароль слишком длинный. Максимум 8 символов.";
        if(!p.matches("[A-Za-z0-9_]+"))return "В пароле разрешены только английские буквы, цифры и _.";
        return null;
    }

    private String message(Exception e){
        String m=e.getMessage();if(m==null)return "Не удалось связаться с сервером.";
        if(m.contains("username_taken"))return "Этот юзернейм уже занят.";
        if(m.contains("avatar_too_large"))return "Фото больше 5 МБ. Выбери файл поменьше.";
        if(m.contains("invalid_credentials"))return "Неверный ник или пароль.";
        if(m.contains("unauthorized")||m.contains("session_expired")||m.contains("token_expired")||m.contains("invalid_session"))return "Сессия завершилась. Войди снова.";
        if(m.contains("server_sleeping")||m.contains("http 502")||m.contains("http 503")||m.contains("http 504")||m.contains("sockettimeoutexception")||m.contains("read timed out"))return "Сервер уснул. Подождите около 10 секунд и перейдите.";
        if(m.contains("timeout")||m.contains("failed to connect")||m.contains("Unable to resolve host")||m.contains("network is unreachable"))return "Не удалось подключиться к серверу за 5 секунд. Возможно, мешает VPN или есть проблемы с интернетом.";
        if(m.contains("username_too_short"))return "Юзернейм слишком короткий.";
        if(m.contains("username_too_long"))return "Юзернейм слишком длинный.";
        if(m.contains("username_invalid_characters"))return "В юзернейме разрешены только английские буквы, цифры и _.";
        if(m.contains("password_too_short"))return "Пароль слишком короткий.";
        if(m.contains("password_too_long"))return "Пароль слишком длинный.";
        if(m.contains("password_invalid_characters"))return "В пароле разрешены только английские буквы, цифры и _.";
        if(m.contains("server_error"))return "Ошибка на сервере. Попробуй позже.";
        return "Не удалось выполнить запрос: "+m;
    }

    private final class SnowfallView extends View {
        private final Paint snowPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
        SnowfallView(Context context) {
            super(context);
            setWillNotDraw(false);
            setClickable(false);
            snowPaint.setColor(Color.WHITE);
            snowPaint.setAlpha(170);
            snowPaint.setStyle(Paint.Style.FILL);
        }
        @Override protected void onSizeChanged(int w,int h,int oldw,int oldh) {
            super.onSizeChanged(w,h,oldw,oldh);
            float density=getResources().getDisplayMetrics().density;
            if(!snowInitialized){for(int i=0;i<FLAKE_COUNT;i++){snowX[i]=snowRandom.nextFloat()*Math.max(1,w);snowY[i]=snowRandom.nextFloat()*Math.max(1,h);snowSpeed[i]=(18f+snowRandom.nextFloat()*28f)*density;snowRadius[i]=(0.7f+snowRandom.nextFloat()*1.5f)*density;snowDrift[i]=(snowRandom.nextFloat()-.5f)*14f*density;}snowInitialized=true;}
            else if(snowLastWidth>0&&snowLastHeight>0&&(snowLastWidth!=w||snowLastHeight!=h)){float sx=(float)w/snowLastWidth,sy=(float)h/snowLastHeight;for(int i=0;i<FLAKE_COUNT;i++){snowX[i]*=sx;snowY[i]*=sy;}}
            snowLastWidth=w;snowLastHeight=h;
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if(!snowInitialized||!prefs.getBoolean("snow_enabled",true))return;
            float w=getWidth(),h=getHeight();long now=SystemClock.uptimeMillis();if(snowLastFrameTime==0)snowLastFrameTime=now;float dt=Math.min(0.05f,Math.max(0f,(now-snowLastFrameTime)/1000f));snowLastFrameTime=now;
            for(int i=0;i<FLAKE_COUNT;i++){canvas.drawCircle(snowX[i],snowY[i],snowRadius[i],snowPaint);snowY[i]+=snowSpeed[i]*dt;snowX[i]+=snowDrift[i]*dt;if(snowY[i]>h+dp(4)){snowY[i]=-dp(4);snowX[i]=snowRandom.nextFloat()*Math.max(1,w);}if(snowX[i]<-dp(4))snowX[i]=w+dp(4);if(snowX[i]>w+dp(4))snowX[i]=-dp(4);}
            postInvalidateDelayed(16);
        }
    }

    private LinearLayout panel(){
        LinearLayout p=new LinearLayout(this);p.setOrientation(LinearLayout.VERTICAL);
        p.setPadding(dp(16),dp(16),dp(16),dp(16));
        p.setBackground(glass(0xD9272D49,0xCC292744,22));
        return p;
    }
    private LinearLayout usernameField(EditText input,String hint){
        LinearLayout wrap=new LinearLayout(this);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        wrap.setGravity(Gravity.CENTER_VERTICAL);
        wrap.setPadding(dp(15),0,dp(12),0);
        wrap.setBackground(glass(0xCC171B2C,0xCC252A43,16));
        TextView prefix=label("@",15,WHITE,true);
        wrap.addView(prefix);
        input.setSingleLine(true);
        input.setHint(hint);
        input.setTextColor(WHITE);
        input.setHintTextColor(MUTED);
        input.setTextSize(14);
        input.setPadding(dp(3),dp(11),dp(3),dp(11));
        input.setBackgroundColor(Color.TRANSPARENT);
        wrap.addView(input,new LinearLayout.LayoutParams(0,-2,1));
        return wrap;
    }
    private EditText field(String hint,boolean secret){
        EditText e=new EditText(this);e.setSingleLine(true);e.setHint(hint);
        e.setTextColor(WHITE);e.setHintTextColor(MUTED);e.setTextSize(14);
        e.setPadding(dp(15),dp(11),dp(15),dp(11));
        e.setBackground(glass(0xCC171B2C,0xCC252A43,16));
        if(secret)e.setInputType(129);
        return e;
    }
    private Button button(String text,int color,int textColor){
        Button b=new Button(this);b.setText(text);b.setTextColor(textColor);b.setTextSize(12);
        b.setTypeface(Typeface.DEFAULT,Typeface.BOLD);b.setAllCaps(false);
        b.setPadding(dp(12),0,dp(12),0);b.setMinHeight(dp(46));b.setBackground(glass(color,color,18));
        return b;
    }
    private GradientDrawable glass(int top,int bottom,int radius){
        GradientDrawable d=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{top,bottom});
        d.setCornerRadius(dp(radius));
        if((top>>>24)!=0)d.setStroke(dp(1),0x227E9CCB);
        return d;
    }
    private String initials(String s){if(s==null||s.isEmpty())return "K";return s.substring(0,1).toUpperCase();}
    private TextView label(String s,int size,int color,boolean bold){
        TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);
        if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return t;
    }
    private void add(LinearLayout p,View v,int top){
        LinearLayout.LayoutParams lp=params();lp.topMargin=dp(top);p.addView(v,lp);
    }
    private LinearLayout.LayoutParams params(){return new LinearLayout.LayoutParams(-1,-2);}
    private int dp(int n){return (int)(n*getResources().getDisplayMetrics().density+.5f);}
    private void showStatus(String s){if(status!=null)status.setText(s);}
    private void hideKeyboard(){
        try{((InputMethodManager)getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(password.getWindowToken(),0);}
        catch(Exception ignored){}
    }
    private String appVersion(){
        try{
            String value=getPackageManager().getPackageInfo(getPackageName(),0).versionName;
            if(value!=null&&!value.isEmpty())return value;
        }catch(Exception ignored){}
        return "unknown";
    }

    private void footer(){
        TextView f=label("K.C.H.  •  FOUNDATION BUILD",9,MUTED,false);f.setGravity(Gravity.CENTER);add(root,f,26);
        TextView c=label("kach0ta  ·  vo1dka  ·  r3z0n  ·  a1r1s  ·  v"+appVersion(),8,Color.rgb(102,105,130),false);
        c.setGravity(Gravity.CENTER);c.setAlpha(.65f);add(root,c,8);
    }
    @Override protected void onDestroy(){super.onDestroy();io.shutdown();}
}
