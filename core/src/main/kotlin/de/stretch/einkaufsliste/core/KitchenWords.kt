package de.stretch.einkaufsliste.core

/** Wörter aus Rezepten; damit erkennt [Scan] Lesefehler wie "Zwiebelu" oder "Kase". */
internal object KitchenWords {
    val all: Set<String> by lazy { list.split(Regex("""\s+""")).toSet() }

    /** Nennt der Name etwas aus der Küche? "Magerquark" endet auf "quark". */
    fun knows(name: String): Boolean = name.split(rx("""[^\p{L}]+""")).filter { it.firstOrNull()?.isUpperCase() == true }.map { it.lowercase() }.any { w -> w in all || (4 until w.length).any { w.takeLast(it) in all } }

    private const val list = """aal abdecken abend abendessen abgedeckt abgekühlt abgekühlten abgetropft abgetropfte abgießen abkühlen ablöschen abreiben abschaben abschmecken abschneiden abschrecken
        abseihen absieben abspülen abtrocknen abtropfen abwaschen abziehen agavendicksaft ahorn ahornsirup alfredo alle allerdings alles als alufolie ananas anbraten andere
        andicken andickt andrücken andünsten anfangen angießen anis anrichten anrösten anschließend anschneiden anschwitzen apfel apfelessig apfelkuchen apfelmus apfelringe
        apfelsaft apfelstrudel apfelwein aprikosen aprikosenmarmelade arbeitsfläche arbeitszeit aroma aromatisch art artischocken artischockenherzen aubergine auberginen auch auf
        aufgehen aufgetaut aufgetaute aufgießen aufheben aufheizen aufkochen auflauf auflaufform auflaufformen aufläufe aufplatzt aufrollen aufschlagen aufstrich aufteilen
        aufwärmen aus ausbacken ausdrücken ausflockt ausgekühlt ausgerollten ausgetretene auskühlen auslegen auspressen ausrollen ausschalten aussieht ausstechen austern avocado
        avocadocreme avocadoöl babyspinat backblech backen backform backofen backofens backpapier backpulver backrohr backzeit bacon baguette baiser balsamico balsamicoessig
        bambussprossen banane bananen bananenscheiben bandnudeln barsch basilikum basmatireis batate bauernfrühstück bayrischkraut bechamel becher bedarf bedecken beere beeren
        bei beide beiden beifuß beilage beim belegen belieben bergkäse beschichtete beschichteten besonders besser besteck besten bestreichen bestreuen bestreut bestäuben bete
        beträgt beträufeln biber bindet bio bis biskuit biss bissfest bitter bitterschokolade blanchierte blatt blattsalat blattspinat blaubeeren blaue blauschimmelkäse blech
        bleiben bleibt blumenkohl blumenkohlreis blumenkohlröschen blätter blätterteig bockwurst boden bohnen bohnenkraut bourbon braten bratensoße bratfett bratkartoffeln
        bratpfanne bratwurst bratwurstschnecke bratöl brauchen braun braune braunem braunen brauner brei breite brokkoli brombeeren brot bräunt bröselig bröseln brötchen brühe
        brühwürfel buchweizen buchweizenmehl bulette buletten bulgur bund buntes burger butter butterflocken butterkekse buttermilch butternut butterschmalz bärlauch béchamelsoße
        bündel calvados camembert cannelloni carbonara cashew cashewkerne cashewnüsse cayenne cayennepfeffer champignon champignons cheddar cheeseburger cheesesteak cherrytomaten
        chiasamen chicorée chili chiliflocken chilipulver chilis chilischoten chinakohl chorizo chutney ciabatta clementinen cocktailtomaten cognac cointreau cornflakes couscous
        cranberries creme cremig cremige croutons crêpes curry curryblätter currypaste currypulver currysoße dabei damit dampf dampfgarer danach dann darauf darin darüber das
        dattel datteln dazu deckel decken dekorieren dem den der derselben des deshalb dick dicke dicker die dill dinkel dinkelmehl dinkelnudeln dip direkt doppelrahmfrischkäse
        doppelrahmstufe dose dosen dosentomaten dotter drei dressing dressings dritten drücken dunkelbraun durch durchgaren durchmischen durchrühren durchschwenken durchsieben
        durchziehen durchzieht dörrpflaumen dünn dünne dünnen dünner dünsten eckige edamame edelbitter edelsüß edelsüßes eidotter eier eigelb eigelbe eigenen eimasse ein
        einarbeiten eindrücken eine einem einen einer einfetten einfrieren eingelegte eingeweichte eingeölten einkochen einmal einrühren einschneiden eintopf einweichen
        einweichzeit eis eisbergsalat eischnee eiskaltes eiswasser eiswürfel eiweiß eiweiße emmentaler endivien ente entenbrust entenfett entfernen entkernen entkernt entkernte
        entsaften entsteht entstielen erbse erbsen erdbeeren erdnuss erdnussbutter erdnussöl erdnüsse erdäpfel erhitzen erhöhen erkalten ersetzt erst erwachsene erwärmen erythrit
        espresso essen essig esslöffelweise estragon etwa etwas fajita farfalle faser fassen feigen fein feine feldsalat fenchel fenchelsamen fertig fertige fertigen
        fertigstellen fest feste festen fester feta fett fettschicht feuchten feuerfeste fingern fisch fischfilet fischsoße fischstäbchen flammkuchen fleisch fleischbrühe
        fleischbällchen fleischklößchen fleischwurst flocken flockt flüssiger flüssigkeit flüssigrauch focaccia folie forelle form formbaren formen frikadelle frikadellen frisch
        frische frischem frischen frischer frisches frischhaltefolie frischkäse frittata frittieren fruchtfleisch fruchtig fruchtige frühlingszwiebel frühlingszwiebeln frühstück
        fusilli fäden färbt füllen füllung fünf fünfzehn für gabel gabelspaghetti galgant gans ganz gar garen garnelen garnieren garnitur garzeit gebacken gebackene geben
        gebraten gebratene gebratenem gebratener gebräunt gebäck geflügel geflügelbrühe geflügelsalami gefroren gefrorene gefüllt gefüllte gehackt gehackte gehackten gehackter
        gehacktes gehen gehobelt gehobelte gekocht gekochte gekochten gekochter gelatine gelb gelbe gelben gelber gelee gelegentlich gelöst gemahlen gemahlene gemahlenen
        gemahlener gemischt gemischtes gemüse gemüsebrühe gemüsebrühpulver gemüsefond gemüsezwiebel gepressten geputzt geputzte geraspelt geraspelte gerebelt gerebelter gericht
        gerieben geriebene geriebenen geriebener gerste geröstet geröstete geröstetem gesalzen gesamtzeit geschlagen geschlagene geschmack geschmolzen geschmolzene geschmorte
        geschnitten geschnittene geschnittenen geschroteter geschält geschälte geschälter gesiebt gestiftelt gestoßen gestrichen gestrichene getrocknete gewaschen gewaschenen
        gewünschte gewünschten gewürfelt gewürfelte gewürfelter gewürz gewürze gewürzgurken gewürznelken gießen glas glasig glatt glatte glattrühren glattstreichen gleich
        gleichmäßig gleichmäßigen gläser gläsern gnocchi goldbraun goldgelb goldgelbe goldleinmehl gouda grad granatapfel grapefruit gratin gratinieren griechischer grieß grill
        grillen grillfunktion grob groben groß große großen großer größer größere grün gründlich grüne grünem grüner grünes grünkohl gugelhupf gugelhupfform gulasch gulaschsuppe
        gurke gurken gusseisern gut gutem gyros gyrosfleisch gänse gänsebraten habaneros hacken hackfleisch hackpfanne haferdrink haferflocken hafermilch hagelzucker halb halbe
        halben halbes halbieren halten hammelfleisch handmixer handrührgerät handschuhe handvoll hanfsamen harissa hart hase haselnuss haselnusskerne haselnüsse hat hauptgericht
        hauptspeise haut hautseite heben hefe hefeflocken hefeteig hefewürfel heidelbeeren heiß heißen heißer heißluft hellbraun helle heller helles her herausheben herauslösen
        herausnehmen herd herzhaft himbeeren himbeermarmelade hineingeben hineingießen hinzufügen hinzugeben hirsch hirse hitze hohe hoher hokkaido hokkaidokürbis holunder
        holzlöffel honig honigmelone huhn hummus hähnchen hähnchenbrust hähnchenbrustfilet hähnchengeschnetzeltes hälfte hält händen häuten hühnerbrust hühnerbrühe hühnerei
        hühnereier hühnerfleisch ihr ingwer ingwerwurzel innen innenfilet instant inzwischen isst ist italienische italienischen jakobsmuscheln jede jetzt jeweils joghurt
        joghurts johannisbeeren junge jungen kaffee kaffeepulver kaffeesahne kaiserschmarrn kakao kalb kalbfleisch kalbsfond kalbsschnitzel kalt kalte kalten kalter kaninchen
        kapern karamell karamellisieren kardamom karotte karotten kartoffel kartoffelbrei kartoffelmasse kartoffeln kartoffelpresse kartoffelpüree kartoffelsalat kartoffelstärke
        kasserolle kastanien kategorie keks kekse kelle kerbel kern kerne kerniger kerntemperatur ketchup ketchups keto ketogen kichererbsen kichererbsenmehl kidneybohnen kimchi
        kinder kirschen kirschtomaten kirschwasser kiwi klebrigen klein kleine kleinen kleiner kleingeschnitten kloß klumpen klumpt klöße knackig kneten knethaken knoblauch
        knoblauchpresse knoblauchpulver knoblauchzehe knoblauchzehen knolle knollensellerie knusprig knödel knödeln knöpfle kochbanane kochen kochend kochendem kochendes
        kochlöffel kochsahne kocht kochtopf kochtöpfe kochwasser kohl kohlrabi kohlrabisalat kokos kokosblütenzucker kokoschips kokosfett kokosflocken kokosmilch kokosraspel
        kokosraspeln kokosöl kompott kondensmilch konfitüre konsistenz kopf kopfsalat koriander koriandergrün korianderpulver korinthen krabben krautsalat kresse kreuzkümmel
        krokant kroketten kruste kräftig kräuter kräuteressig kräutern kräuterseitling krümelig kuchen kuchenform kuchenteig kugel kugeln kurkuma kurz kuvertüre käse käsekuchen
        käsespätzle köcheln körner körnigen körniger küche küchenkrepp küchenmaschine küchenpapier küchentuch küchlein kühl kühlen kühlschrank kühlschranks kühlzeit kümmel
        kümmelsamen kürbis kürbiskerne kürbiskernöl lachs lachsfilet lagen lamm lammfilet lammfleisch lammkeule lange langen langsam lasagne lasagneplatten lassen lauch
        lauchstangen lauchzwiebel lauchzwiebeln lauwarm lauwarme lauwarmen lauwarmer lauwarmes lebensmittelfarbe leber lebkuchen lebkuchengewürz legen legt leicht leichten
        leinsamen leinsamenmehl leiste letzten liebstöckel likör limette limetten limettensaft linsen lorbeer lorbeerblatt lorbeerblätter lorbeerblättern luftdicht längliche
        längs lässt löffel löffeln lösen macht mag magerer magerquark magerquarks maggi mairübchen mais maiskolben maismehl maisstärke majoran makkaroni makrele malzbier mama
        mandarinen mandel mandelblättchen mandelmehl mandelmilch mandeln mandelsplitter mandelstifte mango mangold margarine marinade marinieren marinierte marmelade marmorkuchen
        maronen marshmallows marzipan marzipanrohmasse masala mascarpone masse matjes maultaschen mayonnaise medium meerrettich meersalz mehl mehle mehligkochende mehlmischung
        mehr melone menge mengen messer messerspitze mett mettwurst miesmuscheln milch milchreis mild milder mildere mind mindestens mineralwasser minute minuten minze mirabellen
        miracel mirin mischen mit mitbraten mitdünsten mitgaren mitkochen mitpürieren mitrösten mitschwenken mittag mittagessen mittelgroß mittelgroße mittelgroßen mittelscharfer
        mittlere mittleren mittlerer mixen mohn mohnsamen molke morcheln morgen mousse mozzarella muffin muffinblech muffinförmchen muffins mulden mungbohnen muscheln muskat
        muskatnuss muskatnüsse muss möhre möhren mühle mürbeteig nach nachspeise nacht nachtisch natron natur naturjoghurt naturreis nehmen nektarinen nelken nelkenpulver nicht
        nichts niedriger nimmt noch normale nougat nudel nudeln nudelsalat nudelteig nudelwasser nur nuss nussmus nutella nächsten nährwerte nüsse ober obere oberfläche obst oder
        ofen ofenfesten ofens offen ohne olive oliven olivenöl oma omas omelett opas optional orange orangen orangenlikör orangensaft orangenschale orangensoße orecchiette
        oregano ouzo paar packung packungen packungsangabe palmkohl palmzucker panade pancakes pancetta panieren paniermehl paniert papaya papier paprika paprikamark
        paprikapulver paprikaschote paprikaschoten paranüsse parmesan parmesans passata passen passierte passierten passt pasta pastinake pastinaken pecorino pellen
        pellkartoffeln penne peperoni perlgraupen perlzwiebeln person personen pesto petersilie pfanne pfannen pfannengericht pfannkuchen pfeffer pfefferkörner pfefferminze
        pfeffern pfifferlinge pfirsich pfirsiche pflanzenmargarine pflanzenöl pflaumen pflaumenmus philly pilze pilzen pinienkerne pinienkernen pistazien pizza pizzaböden
        pizzakäse pizzastein plätzchen polenta pommes porree porreestange portion portionen portionieren portionsweise portulak portwein preiselbeeren presse pressen prise prisen
        probieren provence prüfen puddingpulver puder puderzucker puderzuckers pul pulled pumpernickel pute putenbrust putenfleisch putengeschnetzeltes putenschnitzel putzen
        päckchen pürieren pürierstab quadratische quark quarks quarkteig quellen quer quiche quinoa quitte radicchio radieschen rahm rand rapsöl raspeln ratatouille rauchsalz
        rautenförmig ravioli rawit rebhuhn rechteckig reduzieren reduziert reh rehrücken reibe reiben reichlich reife reihenfolge reis reisessig reismehl reismilch reisnudeln
        reiswaffeln reste restliche restlichen restliches rettich rezept rezepte rhabarber ricotta riesengarnelen rigatoni rind rinderbrühe rinderfilet rindergulasch rinderhack
        rinderhackfleisch rindersteak rindfleisch ringe rippchen risotto risottoreis rispe rispen rispentomaten roggenbrot roggenmehl roh rohrohrzucker rohrzucker rolle rosa
        rosenkohl rosenscharf rosinen rosmarin rosmarinnadeln rote roten rotkohl rotkraut rotwein rouladen rouladenfleisch rucola ruhen rum rumaroma rumpsteak rund runde
        rundkornreis rundum räucherlachs räuchertofu röllchen römersalat röschen rösten rösti rübe rüben rübenkraut rührei rühren rührteig safran safranfäden saft sahne
        sahnequark sahnesoße sahnesteif salami salat salatcreme salatdressing salatgurke salatherzen salatkräuter salbei salbeiblätter salz salzen salzig salziger salzwasser
        samen samt sardellen sardellenfilets sardinen satt sauberes sauer sauerbraten sauerkraut sauerrahm sauerteig saure scampi schafskäse schale schalotte schalotten scharf
        scharfe scharfen scharfer schaumig schaumige schaumkelle schaumwein scheibe scheiben schichten schichtkäse schinken schinkenspeck schinkenwürfel schlagen schlagsahne
        schleudern schluss schmale schmalz schmand schmeckt schmelzen schmelzkäse schmoren schnaps schneebesen schneiden schnell schneller schnittfest schnittlauch schnittlauchs
        schnitzel schoko schokolade schokoladenglasur schokoladenraspel schokostreusel schollenfilet schon schote schoten schraubglas schritt schulter schupfnudeln schuss
        schwache schwacher schwarz schwarze schwarzen schwarzer schwarzwurzeln schwarzwälder schwein schweinefilet schweinefleisch schweinegulasch schweinehack schweinenacken
        schweineschmalz schweineschnitzel schweineschulter schwenken schwierigkeit schälen schärfe schüssel schüsselrand schütteln sechs seelachs seelachsfilet sehr sein seite
        seiten sekt sellerie sellerieknolle semmel semmelbrösel semmelknödel semmeln senf serrano servieren sesam sesamkörner sesamöl shiitake sich sie sieb sieben siehe sind
        sirup sobald sofort sojadrink sojamilch sojasauce sojasoße sojasprossen sonnenblumenkerne sonnenblumenöl sonntag sonst soße soßen spaghetti spalten spareribs spargel
        spargelspitzen sparschäler speck speckwürfel speckwürfeln speisequark speisestärke speiseöl spekulatius spiegeleier spiegeleiern spieße spinat spinatblätter
        spiralschneider spitzkohl springform spritzer sprossen spätzle spülen stampfer standmixer stange stangenbrokkoli stark starke starker statt stattdessen staubzucker
        staudensellerie steak steakstreifen steckrübe steckrüben steigern stein steinpilze stellen sterne stiele stifte stocken streifen streng streuen streusel streuselkuchen
        strudel strudelteig stunden stäbchenprobe stärke stärkehaltiges stück stücke stücken stückige stückigen suppe suppen suppengemüse suppengrün suppenhuhn suppenwürze sämig
        säure süß süße süßem süßen süßer süßkartoffeln süßsauer süßspeise süßstoff tag tage tagliatelle tahin tahini tamari tante tasse tee teelöffel teig teigplatte teilen
        teilentöltes teller thunfisch thymian thymianzweig tiefgekühlt tiefkühlerbsen tiefkühlspinat tintenfisch tipps toast toastbrot tofu tomate tomaten tomatenketchup
        tomatenkuchen tomatenmark tomatenmischung tomatenpüree tomatensaft tomatensauce tomatensoße topf topfen torte tortellini tortenboden tortenguss tortenplatte tortilla
        tortillas tragen trauben traubenkernöl trocken trockene trockenen trockener trockenhefe trocknen tropfen truthahn trüffelöl tsatsiki tupfen töpfe umdrehen umluft
        umluftgrill umrühren und ungekochte ungesüßte unten unter unteren unterheben unterhitze unterkneten untermischen unterrühren untertasse unterziehen vanille vanilleeis
        vanilleextrakt vanillepudding vanillepuddingpulver vanilleschote vanillezucker vanillinzucker variante vegan vegane veganer veganes vegetarisch vegetarische vegetarischer
        verarbeiten verdampft verdoppeln verfeinern verletzen verlängern vermengen vermischen verquirlen verrühren verschließbares verschließen verschlossen verstreichen
        verteilen verziehen verzieren viel vier viertel vierteln vinaigrette vollkornbrot vollkornmehl vollkornnudeln vollmilch vollmilchschokolade vollrohrzucker vollständig vom
        von vor vorbacken vorbereiten vorbereitung vorbereitungszeit vorgebackene vorgegarte vorgekochter vorheizen vorsichtig vorspeise wacholderbeeren wachteleier waffeleisen
        waffeln walnuss walnusshälften walnusskerne walnussöl walnüsse walnüssen warm warmem warmen warmer warmes warmhalten warten wasabi waschen wasser wasserbad wassermelone
        weglassen weich weichen weicher wein weinbrand weinbrandbohnen weinessig weinstein weintrauben weitere weizen weizengrieß weizenmehl weizenstärke weißbrot weiße weißem
        weißen weißer weißes weißkohl weißkraut weißwein weißweinessig wenden wenig wenn wer werden wickeln wie wiener wild wildkräuter wildreis wildschwein wird wirsing
        wirsingkohl woche wochen wok wokpfanne wolfsbarsch worcestersoße wurst wurzel wurzelgemüse würfel würfeln würfelzucker würstchen würzen würzig würziger xanthan zander
        zartbitter zartbitterkuvertüre zartbitterschokolade zarte zartem zehe zehen zehn zeit zerbröseln zerbröseltem zerbröselten zerdrücken zerkleinern zerkrümeln zerlassen
        zerlassene zerlassener zerlaufen zerpflücken zerstampfen zerstoßen zerteilen ziege ziegenfrischkäse ziegenkäse ziegenkäserolle ziehen ziehzeit zimt zimtpulver zimtstange
        zimtstangen zitrone zitronen zitronenabrieb zitronengras zitronenmelisse zitronensaft zitronensafts zitronenschale zitronenspaghetti zitronenspalten zitronenthymian
        zubereiten zubereitung zubereitungszeit zucchini zucker zuckerfreie zuckerfreier zuckerguss zuckerrübensirup zuckers zuckerschoten zuerst zufügen zugabe zugeben zugedeckt
        zugießen zuletzt zum zunächst zur zurück zusammen zusammenfallen zutat zutaten zwei zweig zweige zweite zweiten zwetschgen zwieback zwiebel zwiebeln zwischen
        zwischendurch zwölf zählt äpfel öfter öls ölteig über überbacken übergießen übernacht übrig übrige übrigen"""
}
