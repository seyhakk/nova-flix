"""Filter the scraped AI Film Flix catalog down to AI movies and videos.

Rules are intentionally metadata-driven. The site indexes everything as an
"AI Feature", so watch-page labels cannot distinguish trailers, tutorials,
documentaries, Indian-language uploads, or real footage. This module removes
those categories and keeps everything else, since the source catalog is an
AI film/video site.
"""
from __future__ import annotations

import argparse
import collections
import json
import re
from pathlib import Path

# Some uploads explicitly disclaim being AI (e.g. real-footage comparisons).
NOT_AI_RE = r"(?i)(?<![a-z])(?:no|without|not|isn'?t|is\s+not)\s+ai(?![a-z])"

# ---------------------------------------------------------------------------
# Exclusions
# ---------------------------------------------------------------------------
INDIAN_RE = r"""(?ix)
 bollywood|tollywood|kollywood|sandalwood|mollywood|pollywood|chhollywood
 | south[\s-]+indian|south\s+ki\s+cinema
 | \b(?:hindi|telugu|tamil|kannada|malayalam|bhojpuri|marathi|gujarati|punjabi
   | indian|india|desi|assamese|odia|oriya|manipuri|kokborok|tiprasa|tripuri
   | rajasthani|haryanvi|maithili|sanskrit|urdu|kathai|madhuram|jyotsana
   | gujrat|gujarat|mumbai|chawl|pind|sothanaigal|biggboss|bigg\s+boss
   | salmankhan|katrinakaif|amitabh|rekha|akshay\s+kumar|ajay\s+devgan
   | honey\s+singh|ranbir|prabhas|rajinikanth|allu\s+arjun|thalapathy
   | dhanush|nayanthara|rashmika|ganesha|hanuman|ramayana|mahabharat
   | mahabharata|bhagavad|krishna|durga|lakshmi|saraswati|kali|kaliyug
   | mahakali|mahadev|parvati|shiv|shiva|kalki|raktabeej|eklavya|chivari
   | varam|abhisarika|chathrapathi|shivaji|maharana|pratap|haldighati
   | kurukshetra|purana|puranas|chudel|aatank|khulasa|gaon
   | goriyan|kaliyan|aayush|baburao|lakh|lakhs|crore|crores|rupee|rupees
   | ias\s+officer|beti|beta|bhai|behen|saas|bahu|rishta|shaadi|vivah
   | sasural|mayka|parivaar|kutumb|kismat|naseeb|takdir|qismat|bhabhi
   | devar|jethani|didi|didi|chudail|daayan|dayan|shraap|shaap|tantrik
   | naagin|ichadhari|pakistan|pakistani|lahore|karachi|islamabad
   | rawalpindi|multan|peshawar|sindh|bengal|bengali|bangladesh|dhaka
   | kolkata|knight\s+riders|ipl|mx\s+player
   | salman\s+khan|shah\s+rukh|virat\s+kohli|bhagat\s+singh|priyanka\s+chopra
   | alia\s+bhatt|kangana|ajith|suriya|aamir|vijay
   | ramadan|ramzan|hazrat|allah|quran|islamic|hindu
   | diwali|holi|navratri|garba|dandiya|puja|pooja|aarti|mandir|masjid
   | namaz|roza|iftar|sehri|eid|muharram|bakrid
   | intizar|muntazir|hasad|zanjeerain|khaali|kursi|qurbani|ayaan|meher
   | tere\s+baad|bewafa|dhadkan|takdeer|taqdeer|dastaan|afsana|shayari|nazm
   | sasural|susral|devrani|jethani|nanad|gharwali|biwi|shohar|ladki|ladka
   | gareeb|ghamandi|badla|inteqam|intiqam|judaai|ruswai|majboor|bebasi
   | sukoon|duaayein|khwab|armaan|tamanna|nafrat|aashiq|aashiqui|mannat
   | bharat|chennai|delhi|hyderabad|pune|ahmedabad|jaipur
   | lucknow|patna|bhopal|indore|nagpur|surat|vadodara|coimbatore|madurai
   | kochi|thiruvananthapuram|vizag|shadi|zaviyar|aaira|mirha|arham|zimal
   | az\s+qalam|mahnoor|zang\s+laga\s+tala|iqbal\s+niyazi|tajuddin
   | hindishortfilm|shortfilmhindi|indianshortfilm)\b
 | \b(?:mera|meri|tera|teri|tum|aap|woh|yeh|nahi|nahin|kya|kaise|kyun|kyon
   | kahan|kaun|kuch|bahut|bohot|accha|acha|pyar|pyaar|ishq|mohabbat|dosti
   | zindagi|maut|raaz|kahani|kahaani|nazar|jaadu|jadoo|aatma|bhooth|bhoot
   | pret|naal|dil)\b
 | ruchi\s+aarav|dikshant|thoibiningthz
"""

# Indic scripts: Devanagari, Bengali, Gurmukhi, Gujarati, Oriya, Tamil, Telugu,
# Kannada, Malayalam. Any film title/description in these is dropped.
INDIC_SCRIPT_RE = r"[ऀ-ॿঀ-৿਀-੿઀-૿଀-୿஀-௿ఀ-౿ಀ-೿ഀ-ൿ]"

# Urdu-specific letters (ٹ ڈ ڑ ں ھ ہ ے ۓ); Arabic/Persian do not use these.
URDU_SCRIPT_RE = r"[ٹڈڑںھہےۓ]"

DOC_RE = r"""(?ix)
 \b(?:documentary|documentaries|docuseries|docu-?series|docu-?film|docufilm
   | documentarian|documenting|documentary-style|mini-?documentary
   | true[\s-]+crime\s+documentary)\b
 | reconstructing\s+history|history\s+verse|relax\s+history|factum\b|mindrush\b
 | documenting\s+agi|australia\s+reality\s+tv|jame'?s\s+history
 | \b(?:dark\s*history|true\s+history|ancient\s+history\s+documentary)\b
"""

NON_MOVIE_RE = r"""(?ix)
 # news / talk / education / reviews
 \b(?:news|podcast|interviews?|tutorials?|course|guia|guía|curso|aula|explained
   | explainer|breakdown|analysis|commentary|reviews?|reacts?|reactions?
   | unboxing|gameplay|walkthrough|livestream|live\s+stream|streams?|streaming
   | vlog|q&a|ama|weekly|recap|newsletter|roundup|updates?|showreel|demo
   | benchmark|comparison|ranking|ranked|keynote|webinar|workshop|teaser
   | featurette|behind\s+the\s+scenes|making\s+of|bts|press\s+conference
   | first\s+look|hands[\s-]+on|launch\s+event|introduction|intro
   | documentation|testimonial|case\s+study)\b
 # trailers, clips, promos
 | \b(?:movie\s+clip|official\s+clip|film\s+clip|clip\s*\(\d{4}\)
   | official\s+trailer|movie\s+trailer|final\s+trailer|title\s+trailer
   | trailer\s+compilation|trailers?|teasers?|upcoming\s+movies|new\s+upcoming
   | promo|advertisement|commercial\s+spot)\b
 # tech / tool / business content
 | how\s+to\b|let'?s\s+play|prompt\s+engineering|web\s+dev|dev\s+news
 | data\s+centers?|ai\s+bubble|newsletter\.|beehiiv
 | \b(?:openai|anthropic|chatgpt|claude|gemini|deepseek|nvidia|llm|llms
   | startup|funding|lawsuit|regulation|subscription|mcp|sdk|gpu|cpu|chip
   | chips|semiconductor|smart\s+glasses|chatbot|receptionist|saas|api
   | saaspocalypse|coatue|faceless\s+(?:channel|video)|passive\s+income
   | online\s+income|sales\s+video|whitelabel|whitelabels|technoearn)\b
 | \b(?:developers|devs|programming|coding|framework|open\s+sourced?
   | source\s+code|repository|github)\b
 # tool / tutorial / model-review formats
 | \b(?:tutorials?|tutoriel|tutoriales|formation|curso|aula|how\s+to|how\s+i
   | step\s+by\s+step|tips\s+and\s+tricks|workflow|prompt\s+engineering
   | prompts?|plugin|plugins|extension|extensions|comfyui|controlnet
   | loras?|unreal\s+engine|blender|benchmark|benchmarks|tested|testing
   | tool\s+review|model\s+review|ai\s+models?|video\s+models?
   | image\s+models?|alternatives?|no[\s-]code|without\s+(?:writing\s+)?
     (?:any\s+)?code|playable\s+(?:3d\s+)?game|for\s+beginners
   | ai\s+filmmaking|make\s+ai\s+(?:short\s+)?films|secret\s+to\s+continuity
   | this\s+video\s+will\s+change|way\s+you\s+make|editors?\b
   | influencers?\s+are|ruining\s+the\s+internet|short\s+history\s+of
   | ai\s+games?|ai\s+automation|make\s+money|side\s+hustle
   | faceless|viral\s+(?:niche|format|video)|grow\s+on\s+youtube
   | testei|melhores|modelos?\s+de\s+ia|faire\s+de\s+l'argent
   | gagner\s+de\s+l'argent|installe\s+le\s+plugin|comment\s+faire
   | ganhar\s+dinheiro|ganar\s+dinero|como\s+fazer
   | how\s+to\s+use|learn\s+how\s+to|google\s+flow\s+(?:trick|storyboard|gratuit|agent)
   | storyboard\s+to\s+video|100%\s*free|forget\s+heygen|talking\s+ai\s+avatars
   | consistent\s+characters|ai\s+filmmaking\s+tutorial|most\s+realistic\s+ai
   | kling\s+\d+(?:\.\d+)?\s+(?:is|just)
   | grok\s+video|stop\s+paying|is\s+insane|just\s+changed|teamily
   | ownventure|pai\s+code|announcing\s+pai|online\s+business|e-?commerce
   | conversions?|marketing\s+mit\s+ki|revoluci[oó]n\s+del\s+video
   | creative\s+product\s+campaign|digital\s+photos
   | why\s+my\s+ai|unlucky\s+funeral\s+date|sues\s+ai
   | fix\s+an\s+app|rewired\s+its\s+own\s+brain|free\s+heart\s+transplants
   | turkey\s+farming|funeral\s+date|business\s+training|black\s+entrepreneurs
   | sales\s+and\s+profit|marketing\s+(?:agency|jobs?)|turned\s+real
   | into\s+an\s+ai\s+heroine|nobody\s+told\s+america
   | tv,\s+ac\s+or\s+washing\s+machine|buying\s+tv|diy\s+planters
   | potato\s+wedges|creative\s+product|product\s+campaign
   | viral\s+ads?|in\s+one\s+click|dreamina\s+2|marketingstudio
   | cinematic\s+universes|gen-?4\.5|pauses?\s+ai
   | tout\s+comprendre|7\s+plans|le\s+test|makes\s+insane
   | bypass\s+ai\s+filters|oublie\s+nano\s+banana|will\s+change\s+how\s+you\s+design
   | script\s+to\s+video|heygen\s+avatar|avatar\s+6
   | keep\s+building|race\s+or\s+slow\s+down|supply\s+chain|fedex
   | actually\s+give\s+you|lesson\s+0|audiobook|character\s+sheet
   | to-do\s+lists|walks\s+through|new\s+way\s+to\s+storyboard
   | storyboard\s+ai\s+videos|micro\s+drama\s+ads|are\s+disgusting
   | jordan\s+belfort|horrible\s+ai|fish\s+audio|using\s+fish
   | test[ée]\s+le\s+storyboard|storyboard\s+google\s+flow
   | ai\s+influencer|influencer\s+2\.0|multiple\s+videos
   | ai\s+avatar|midjourney\s+pros?|any\s+style|style\s+consistent
   | using\s+only\s+higgsfield|cinema\s+studio\s+\d
   | cybersecurity\s+careers|careers?\s+you\s+should\s+know
   | blind\s+audition|chair\s+turns|towards\s+eternity|musalman
   | qabool-e-islam|pehle\s+musalman|original\s+song)\b
 # known non-movie / Indian / music / news channels
 | \b(?:into\s+ai|ai\s+mentors?|moz?ovay|tutor|date\s+un\s+top
   | andre\s+pilli|ludovic|blvckl|syntax|ai\s+arena|smart\s+ai\s+tools
   | ai\s+explorers|roboverse|ai\s+man|ai\s+vs\s+terra|pholars
   | geoff\s+fagien|jerrod\s+lew|screenweaver|palantir|julian\s+dorey
   | century\s+report|tomorrow\s+engineered|kinocheck|noor\s+entertainment
   | magical\s+world\s+of\s+animated|olawale\s+odunuga|think\s+sense
   | royalty\s+free\s+cinematic|z?ippy\s+relax\s+music|drive-in\s+dispatch
   | money\s+blueprint|sarvatra\s+hindutva|trainer\s+saga|baburao
   | ai\s+with\s+aayush|jame'?s\s+history|ryan\s+george\s+extra|zoetra
   | roise\s+yt|lessons\s+in\s+internet\s+culture|get365ai|sunk\s+cost
   | sreejith|kushal\s+singh|dramora|zoya\s+story|mic\s+set|amaan\s+parkar
   | bharat\s+arora|sanwal\s+piya|aj\s+toys|hander\s+memory\s+art
   | legend-anime|maax\s+c|wild\s+odd\s+jobs|anagnorisis|kenverse
   | cine\s+prompt|lost\s+echos|ai\s+world\s+by\s+ash|chivari\s+varam
   | fly\s+designs\s+studio|ai\s+caffe|genflick|nobody\s+&\s+the\s+computer
   | asmongold|faisal\s+shabbir|coatue\s+management|studio\s+tech\s+revolution
   | asif\s+jatt|zero1cine|jon\s+kent|trythisai|cagoule|artturi\s+jalli
   | learnwithkevin|kameron|culture\s+singularity|jack\s+cole
   | ai\s+upskill|ai\s+future|grow\s+with\s+dani|superbash|aiwali|alan\s+ai
   | lex\s+ai|jaxprompten|creating\s+with\s+conor|rand?omai|flash\s+cash
   | ai\s+samson|smart\s+poly|benji|nikandr\s+surkov|beyond\s+frame\s+ai
   | ai\s+race|astrovah|siraj\s+raval|ibrahim\s+kamara|ai\s+border
   | blinksteez|erivelton|or[eè]s\s+ai|best\s+overall\s+film
   | best\s+cinematography|best\s+storytelling|best\s+sound\s+design
   | website|websites|fan\s+experience|3d\s+models?|textures?
   | forget\s+seedance|copy\s+this|millions\s+of\s+views|hidden\s+youtube
   | viral\s+facebook|ai\s+niches?|niche\s+gets|business\s+for\s+me
   | 100k/month|30k/month|\$8m\s+every\s+month|agent\s+desktop
   | filmemachern|nimmt\s+ai|jobs\s+weg|vid[ée]os?\s+ia|j'ai\s+cr[ée][ée]
   | sans\s+cam[ée]ra|sans\s+acteur|mini-?s[ée]ries?|mon\s+premier\s+[ée]pisode
   | test\s+di|immagini\s+ia|intelligenza\s+artificiale|nuovo\s+google
   | como\s+fazer|intelig[êe]ncia\s+artificial|ia\s+de\s+v[íi]deo
   | herramientas|inteligencia\s+artificial|customer\s+data|sales\s+funnel
   | live\s+especial|bastidores|cena\s+in[ée]dita|main\s+bhi|bohat|ajeeb
   | hoon|rozi|roti|madani|registan|jahaz|ghazal|aamir\s+khan
   | zeewaqar\s+husnain|hoorain\s+studio|chai\s+break\s+pictures
   | ager\s+zamana|zauq-e-deen|aistories|aaina-e-ibrat|deen\s+with\s+shakir
   | raza\s+world|aamir\s+somewhere|best\s+tube|stories\s+by\s+maria
   | julian\s+ivanov|dan\s+kieft|nexcopeai
   | liqui\s+ai|lamar\s+tyler|broxten\s+davis|unprompted|daring\s+creatives
   | ur\s+chinese\s+unc|ai\s+gamime|henry\s+ai
   | aaron\s+randall|traffic\s+sales\s+and\s+profit|cr[ée]ateurvid[ée]opc
   | kev\s+the\s+ai\s+guy|glibatree|wealthwise|ultimate\s+ai\s+station
   | ai\s+scope|aiscopex|btsotv|priyanka\s+vibes|landry-s|king\s+charles\s+tv
   | ai\s+n\s+fun|gr[ée]gory\s+beyrouti
   | madponyinteractive|youri\s+van\s+hofwegen|imuurgency|evil\s+pinely
   | philip\s+shane)\b
 # software / tools / courses / money
 | \b(?:academy|school|university|tools?|software|plugin|extension|template
   | preset|install|download|setup|configure|beginner|workflow|gimbal|camera
   | lens|laptop|topaz|upscaler|upscale|capcut|excel|powerpoint|shopify
   | monetize|monetizing|make\s+money|side\s+hustle|discount|coupon
   | promo\s+code|sponsor|sponsored)\b
 | \b(?:create|make|generate|edit|animate)\b.{0,30}\b(?:videos?|images?
   | music|audio|avatars?|characters?)\b
 | \b(?:just\s+made|do\s+this\s+now|link\s+in|use\s+code|try\s+it
   | click\s+here|how\s+does|what\s+is)\b
"""

MUSIC_RE = r"""(?ix)
 \b(?:music|music\s+video|official\s+audio|full\s+album|album|singles?|songs?
   | lyrics?|remix|instrumental|karaoke|visuali[sz]er|playlist|spotify
   | soundcloud|bandcamp|itunes|beatport|orchestra|records|jams|radio\s+edit
   | mixtape|dj\s+set|afro\s+house|deep\s+house|tech\s+house|house\s+music
   | edm|techno|synthwave|synthpop|chillwave|ambient|hip[\s-]hop|emo\s+rap
   | dubstep|drum\s+and\s+bass|trance|lo-?fi|r&b|bassnectar|producer|singer
   | vocalist|composer|soundtrack|jazz|anthem|melody|opera|bossa\s+nova
   | lip[\s-]?sync)\b
 | \b(?:track|hook|chorus|verse|mix|band|beats?|waltz)\b
"""

# Narrow music-format phrases that are safe to match in a description.
MUSIC_DESC_RE = r"""(?ix)
 \b(?:music\s+video|official\s+audio|full\s+album|lyrics?\s+video
   | audio\s+only|visuali[sz]er|streaming\s+on\s+spotify|listen\s+on\s+spotify
   | soundcloud|bandcamp|new\s+single|new\s+album|full\s+song|full\s+track
   | out\s+now\s+on\s+(?:spotify|all\s+platforms)|ai-generated\s+music
   | cover\s+song|song\s+cover|garo\s+cover|music\s+cover|lo-?fi\s+journey
   | listen\s+to\s+(?:more\s+)?music|more\s+music\s+on|песня)\b
"""

# Real-world footage categories that occasionally land in the scraped feed.
REAL_RE = r"""(?ix)
 \b(?:airport|airline|boeing|airbus|aviation|planespotting|flight\s+sim
   | dashcam|bodycam|police\s+chase|wildlife\s+footage|cooking|recipe
   | football|soccer|basketball|cricket|gaming|gameplay|fortnite|minecraft
   | roblox|call\s+of\s+duty|valorant|nintendo|playstation|xbox|switch\s+2
   | steam\s+deck|airplane|aircraft|jet\s+engine|767|737|747|a380)\b
 | \b(?:plane|aircraft|airliner|jet|boeing|airbus)\b.{0,40}
   \b(?:takeoff|take\s+off|landing)\b
 | \b(?:takeoff|take\s+off|landing)\b.{0,40}
   \b(?:airport|runway|plane|aircraft|airliner)\b
"""

# Format words that are reliable only when they appear in a description.
STRONG_DESC_RE = r"""(?ix)
 \b(?:music\s+video|official\s+audio|full\s+album|podcast\s+episode
   | in\s+this\s+tutorial|in\s+this\s+video\s+i|link\s+in\s+description
   | sponsored\s+by|promo\s+code|discount\s+code|sign\s+up\s+(?:now|today)
   | business\s+ideas?|marketing\s+strateg|receptionist|smart\s+glasses
   | data\s+science|ai\s+solutions?\s+engineer)\b
"""

NOT_AI_RE = re.compile(NOT_AI_RE)
INDIAN_RE = re.compile(INDIAN_RE)
INDIC_SCRIPT_RE = re.compile(INDIC_SCRIPT_RE)
URDU_SCRIPT_RE = re.compile(URDU_SCRIPT_RE)
DOC_RE = re.compile(DOC_RE)
NON_MOVIE_RE = re.compile(NON_MOVIE_RE)
MUSIC_RE = re.compile(MUSIC_RE)
MUSIC_DESC_RE = re.compile(MUSIC_DESC_RE)
REAL_RE = re.compile(REAL_RE)
STRONG_DESC_RE = re.compile(STRONG_DESC_RE)

# Creators whose entire channel is off-topic; checked on the full creator name.
CREATOR_BLOCKLIST = {
    "syntax",
    "into ai by dr. ashish bamania",
    "kinocheck horror",
    "paladin - reconstructing history",
    "factum - mindrush",
    "relax history ai",
    "history verse chronicles",
    "south ki cinema",
    "jyotsanaai255",
    "kathai with coffee",
    "madhuram songs",
    "scifi india",
    "amaan parkar",
    "sanwal piya",
    "maax c",
    "dikshant tv",
    "thoibiningthz",
    "zoya story duniya",
    "mic set",
    "sreejith v k balakrishnan",
    "kushal singh",
    "dramora",
    "rhythm rascal",
    "noor entertainment pk",
    "magical world of animated",
    "think sense",
    "ai with aayush",
    "baburaovfx",
    "bharat arora",
    "syntax",
    "into ai by dr. ashish bamania",
    "the century report",
    "tomorrow engineered",
    "julian dorey",
    "palantir",
    "screenweaver: ai filmmaking & storyboard",
    "fatkhur kidz",
    "australia reality tv",
    "ryan george extra plus!",
    "drive-in dispatch",
    "zoetra",
    "roise yt",
    "get365ai",
    "lessons in internet culture",
    "sunk cost",
    "aj toys",
    "hander memory art",
    "legend-anime",
    "ryan rad",
    "royalty free cinematic",
    "zippy relax music",
    "money blueprint",
    "sarvatra hindutva",
    "trainer saga",
    "jame's history",
    "kenverse",
    "wild odd jobs",
    "anagnorisis",
    "ai trailer cinema",
    "hollywood ai trailers",
    "godfather of ai",
    "nickbot jams",
    "sofa king sad boi",
    "tystarblue",
    "gengu ai",
    "tiprasa ai music video",
    "vivad orchestra",
    "geoff nossiter | glass lantern records.",
    "futurehistory10",
    "chadamben ku•rang",
    "kngmkr",
    "cine prompt",
    "lost echos",
    "ai world by ash",
    "chivari varam ai movie studio",
    "fly designs studio",
    "ai caffe'",
    "genflick | make movies",
    "nobody & the computer",
    "asmongold tv",
    "faisal shabbir",
    "coatue management",
    "studio tech revolution",
    "asif jatt",
    "zero1cine",
    "jon kent",
    "trythisai",
    "cagoule ai",
    "artturi jalli",
    "learnwithkevin",
    "kameron",
    "culture singularity",
    "jack cole",
    "ai upskill",
    "ai future",
    "grow with dani",
    "superbash (boxminingai)",
    "aiwalisarkar",
    "alan ai tips",
    "lex ai",
    "jaxprompten ai",
    "creating with conor",
    "randomai",
    "flash cash",
    "ai samson",
    "smart poly",
    "benji’s ai playground",
    "nikandr surkov",
    "beyond frame ai",
    "airace",
    "astrovah",
    "siraj raval",
    "ibrahim kamara",
    "ai border",
    "blinksteez",
    "erivelton",
    "orès ai",
    "gen-free",
    "zoetry ai",
    "creatix studio",
    "vincenzo cosenza",
    "localhost hq",
    "helyz space",
    "james talk",
    "pixelartistry",
    "louis-nicolas • believemy",
    "aivisor",
    "ai outlet",
    "ai dotha",
    "grow with kaz",
    "trainer1300",
    "monetizemind by sam",
    "lines to designs",
    "sophia says",
    "str ai cinema",
    "reply u",
    "tef",
    "matthias dangl",
    "eastern core",
    "fads",
    "cybercrime magazine",
    "ai doomsday",
    "eccentex corporation",
    "olufemii",
    "hey awe",
    "voidwave",
    "ai master siraji",
    "ai stories with keyu",
    "mighelle",
    "eberhard creative",
    "tetouze",
    "dazzreviews",
    "coby does everything",
    "oliver revives the past",
    "armand morin",
    "aiandpixels",
    "soul echoes",
    "kids madani channel",
    "movie warrior",
}

def _clean(value: object) -> str:
    return str(value or "").strip()


def _norm_creator(value: object) -> str:
    return " ".join(_clean(value).casefold().split())


def _text(film: dict) -> tuple[str, str, str, str]:
    title = _clean(film.get("title"))
    creator = _clean(film.get("creator"))
    description = _clean(film.get("description"))
    genres = ", ".join(str(g) for g in (film.get("genres") or []))
    return title, creator, description, genres


def classify_film(film: dict) -> str | None:
    """Return a drop reason, or None when the film should be kept."""
    title, creator, description, genres = _text(film)
    full = " ".join((title, creator, description, genres)).replace("#", " ")
    title_creator = f"{title} {creator}".replace("#", " ")
    creator_key = _norm_creator(creator)

    if NOT_AI_RE.search(" ".join((title, creator, description))):
        return "not_ai_flag"
    if (
        INDIAN_RE.search(full)
        or INDIC_SCRIPT_RE.search(full)
        or URDU_SCRIPT_RE.search(full)
    ):
        return "indian"
    if DOC_RE.search(full):
        return "documentary"
    if creator_key in CREATOR_BLOCKLIST:
        return "nonmovie"
    if NON_MOVIE_RE.search(title_creator):
        return "nonmovie"
    # Strong format words in the description (e.g. "this tutorial", "music
    # video") also mark non-movie entries; title/creator rules above are
    # intentionally broader to avoid false positives in plot summaries.
    if STRONG_DESC_RE.search(description):
        return "nonmovie"
    if MUSIC_RE.search(title_creator) or MUSIC_DESC_RE.search(description):
        return "music"
    if REAL_RE.search(title_creator):
        return "real"
    # The source site is an AI film catalog; everything that survives the
    # category exclusions above is treated as an AI movie/video.
    return None


def apply_filter(films: list[dict]) -> tuple[list[dict], dict[str, int]]:
    """Filter a catalog films list and return (kept, drop_counts)."""
    kept: list[dict] = []
    drops: collections.Counter[str] = collections.Counter()
    for film in films:
        reason = classify_film(film)
        if reason:
            drops[reason] += 1
        else:
            kept.append(film)
    return kept, dict(drops)


def main() -> int:
    parser = argparse.ArgumentParser(description="Filter catalog.json to AI movies and videos.")
    parser.add_argument("catalog", type=Path, help="Input catalog.json")
    parser.add_argument("--output", type=Path, help="Write filtered catalog here")
    parser.add_argument("--report", action="store_true", help="Print drop summary")
    args = parser.parse_args()

    with args.catalog.open(encoding="utf-8") as handle:
        payload = json.load(handle)
    films = payload.get("films") or []
    kept, drops = apply_filter(films)

    if args.report or not args.output:
        print(f"Input: {len(films)}")
        print(f"Kept:  {len(kept)}")
        for reason, count in sorted(drops.items(), key=lambda item: -item[1]):
            print(f"  dropped {reason}: {count}")
    if args.output:
        out = dict(payload)
        out["count"] = len(kept)
        out["films"] = kept
        with args.output.open("w", encoding="utf-8") as handle:
            json.dump(out, handle, ensure_ascii=False, indent=2)
        print(f"Wrote {len(kept)} films to {args.output}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
