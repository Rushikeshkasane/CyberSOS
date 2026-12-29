"""Create balanced training data and a template-separated synthetic holdout."""

from __future__ import annotations

import csv
import json
import random
import unicodedata
from collections import Counter
from difflib import SequenceMatcher
from itertools import product
from pathlib import Path
from typing import Any


ROOT = Path(__file__).resolve().parents[1]
SMALL_PATH = ROOT / "datasets" / "raw" / "marathi_sms_test_small.csv"
SOURCE_PATH = ROOT / "datasets" / "raw" / "marathi_sms_spam.csv"
TRAIN_PATH = ROOT / "datasets" / "raw" / "marathi_sms_1000.csv"
TRAIN_META_PATH = ROOT / "datasets" / "raw" / "marathi_sms_1000_metadata.json"
HOLDOUT_PATH = ROOT / "datasets" / "evaluation" / "marathi_sms_holdout.csv"
HOLDOUT_META_PATH = (
    ROOT / "datasets" / "evaluation" / "marathi_sms_holdout_metadata.json"
)
COLUMNS = ["text", "label"]
SEED = 20261229
NEAR_DUPLICATE_LIMIT = 0.86

# Each entry is (category, label, openings, continuations, example_count).
# The opening/continuation combinations form unique two-part message templates.
TRAIN_BANKS: list[tuple[str, str, list[str], list[str], int]] = [
    (
        "OTP fraud",
        "spam",
        [
            "तुमच्या UPI विनंतीसाठी आलेला OTP <OTP> अजून पडताळलेला नाही.",
            "एका अज्ञात login मुळे तुमचा mobile banking code <OTP> तयार झाला.",
            "तुमचा refund request थांबला आहे; verification code <OTP> उपलब्ध आहे.",
            "तुमच्या SIM च्या नोंदीत बदल दिसतो आणि code <OTP> पाठवला आहे.",
            "नवीन device वरून account उघडण्याचा प्रयत्न झाला; OTP <OTP> नोंदवा.",
            "तुमचा wallet payment pending आहे आणि security code <OTP> तयार आहे.",
            "अनोळखी व्यवहाराची सूचना आली आहे; cancellation OTP <OTP> मिळाला.",
            "तुमच्या card साठी आलेला one-time code <OTP> तातडीने verify करा.",
            "तुमच्या नंबरवरील सेवा बंद होण्याची नोंद झाली; OTP <OTP> विचारला जाईल.",
            "परताव्याची रक्कम तुमच्यासाठी रोखली आहे; code <OTP> वापरावा लागेल.",
            "तुमचा profile verification क्रमांक <OTP> agent कडे पाठवायचा आहे.",
            "बँकेचा representative बोलतोय; account check साठी OTP <OTP> तयार ठेवा.",
        ],
        [
            "तो code <URL> वर भरल्यासच विनंती पूर्ण होईल.",
            "तो फोनवर सांगितल्यावर तुमचे account पुन्हा सुरू करू.",
            "खाते सुरक्षित ठेवण्यासाठी <PHONE> वर त्वरित संपर्क करा.",
            "आजची वेळ संपण्यापूर्वी तो message ला reply करा.",
            "चूक टाळण्यासाठी verification लगेच पूर्ण करा.",
            "refund release करण्याआधी छोटा processing charge भरा.",
            "तपशील न दिल्यास सेवा कायमची थांबेल.",
            "तुमची ओळख पटवण्यासाठी link उघडून माहिती भरा.",
            "रद्द करण्यासाठी हा security code support desk ला द्या.",
            "पुढील पायरीसाठी <URL> मधील form submit करा.",
            "ही विनंती थांबवण्यासाठी <PHONE> वर आलेला call घ्या.",
            "त्याशिवाय pending payment परत मिळणार नाही.",
        ],
        78,
    ),
    (
        "Bank account fraud",
        "spam",
        [
            "तुमच्या बचत खात्यात अनोळखी debit नोंदला आहे.",
            "तुमचे bank account आजच्या तपासणीत hold वर गेले.",
            "तुमच्या card वरून संशयास्पद online व्यवहार झाला.",
            "खात्याचा access कमी वेळात बंद होऊ शकतो.",
            "तुमच्या payment ची रक्कम परत मिळण्यासाठी claim उघडला आहे.",
            "तुमच्या account मधील शिल्लक तात्पुरती freeze झाल्याची नोंद आहे.",
            "नवीन beneficiary मुळे तुमचे net banking रोखले गेले आहे.",
            "तुमच्या debit card ची माहिती पुन्हा confirm करावी लागेल.",
            "बँक खात्याची सुरक्षा तपासणी अपूर्ण दाखवत आहे.",
            "अपूर्ण व्यवहाराबद्दल तुमच्यासाठी urgent refund तयार आहे.",
            "तुमचे खाते verify नसल्याने transfer pending झाला आहे.",
            "बँक प्रतिनिधी म्हणून account security बाबत संदेश पाठवत आहोत.",
        ],
        [
            "पूर्ण card number आणि PIN <URL> वरील form मध्ये लिहा.",
            "ही अडचण दूर करण्यासाठी net banking password पाठवा.",
            "रक्कम सोडवण्याआधी verification fee भरावी लागेल.",
            "खाते पुन्हा सुरू करण्यासाठी <PHONE> वर तपशील सांगा.",
            "आजच link उघडा, नाहीतर व्यवहार कायमचा reject होईल.",
            "refund मिळवण्यासाठी तुमचा OTP <OTP> आम्हाला कळवा.",
            "तुमची ओळख पटवण्यासाठी card details reply करा.",
            "खाते चालू ठेवायचे असल्यास नवीन security code द्या.",
            "पडताळणीचे शुल्क आधी भरल्यानंतरच transfer होईल.",
            "सुरक्षा थांबवण्यासाठी <URL> वर sign in करा.",
            "agent ला कॉल करून account password confirm करा.",
            "तपशील न दिल्यास account access परत मिळणार नाही.",
        ],
        78,
    ),
    (
        "KYC fraud",
        "spam",
        [
            "तुमचे KYC profile अपूर्ण आहे आणि wallet service थांबू शकते.",
            "PAN verification ची अंतिम सूचना तुमच्या account वर आली आहे.",
            "Aadhaar update pending असल्याने mobile banking review मध्ये आहे.",
            "तुमचे KYC आजच्या यादीत incomplete दाखवत आहे.",
            "तुमच्या customer record साठी नव्याने identity check मागितला आहे.",
            "बँक खात्याची पडताळणी अपूर्ण असल्याची सूचना मिळाली आहे.",
            "तुमच्या card profile शी जोडलेला address पुन्हा verify करायचा आहे.",
            "नवीन नियमांनुसार तुमचा account verification थांबलेला आहे.",
            "तुमचा KYC renewal request system मध्ये दिसत नाही.",
            "खाते बंद होण्यापूर्वी identity details update करणे आवश्यक आहे.",
            "तुमच्या digital wallet चे verification पूर्ण झालेले नाही.",
            "PAN आणि account record मध्ये mismatch आढळल्याचा alert आला.",
        ],
        [
            "कागदपत्रांची प्रत <URL> वर upload करून शुल्क भरा.",
            "खाते चालू ठेवण्यासाठी आलेला OTP <OTP> सांगा.",
            "पडताळणीसाठी link उघडा आणि card माहिती भरा.",
            "आजच <PHONE> वर agent शी बोलून तपशील द्या.",
            "नाहीतर तुमचे online व्यवहार बंद होतील.",
            "तातडीने form submit केल्यावरच service सुरू होईल.",
            "processing पूर्ण करण्यासाठी आधी verification amount पाठवा.",
            "तुमची identity नोंद सुरक्षित करण्यासाठी PIN share करा.",
            "review पूर्ण करण्यासाठी login details message करा.",
            "विलंब झाल्यास account वर दंड आकारला जाईल.",
            "ही प्रक्रिया पूर्ण करण्यासाठी bank password आवश्यक आहे.",
            "अधिक माहितीकरिता दिलेल्या link वर sign in करा.",
        ],
        75,
    ),
    (
        "Lottery and prize scams",
        "spam",
        [
            "तुमचा mobile number lucky draw मध्ये निवडला गेला आहे.",
            "तुमच्यासाठी मोठ्या रकमेचे बक्षीस राखून ठेवले आहे.",
            "आजच्या online contest चे तुम्ही विजेते ठरलात.",
            "तुमच्या shopping account ला special prize मिळाले आहे.",
            "तुमचा coupon code मोठ्या gift साठी पात्र ठरला आहे.",
            "विजेत्यांची यादी जाहीर झाली; तुमचे नाव त्यात आहे.",
            "तुमच्या नावावर नवीन smartphone बक्षीस म्हणून नोंदला आहे.",
            "तुमची लॉटरी जुळली असून claim window आता सुरू आहे.",
            "तुमच्या customer ID ला cash reward मंजूर झाला आहे.",
            "तुमच्या ticket वरून bonus amount मिळणार असल्याची नोंद आहे.",
            "तुम्हाला surprise voucher आणि prize money मिळू शकते.",
            "तुमचा game entry पहिल्या क्रमांकावर निवडला आहे.",
        ],
        [
            "रक्कम घेण्याआधी release fee <URL> वर भरा.",
            "courier खर्च जमा केल्यावर gift घरी पाठवू.",
            "कराची रक्कम आधी भरल्याशिवाय claim बंद होईल.",
            "तुमचे bank details पाठवा म्हणजे prize transfer करू.",
            "verification code <OTP> देऊन आजच claim पूर्ण करा.",
            "बक्षीस unlock करण्यासाठी <PHONE> वर लगेच call करा.",
            "processing charge भरल्यावरच voucher मिळेल.",
            "तुमची निवड confirm करण्यासाठी link उघडा.",
            "पावती काढण्यासाठी <URL> वरील माहिती भरा.",
            "विजयाची रक्कम मिळवायला आधी छोटा tax जमा करा.",
            "वेळ संपण्याआधी registration fee पाठवा.",
            "हा offer घेण्यासाठी account number reply करा.",
        ],
        75,
    ),
    (
        "Job and loan scams",
        "spam",
        [
            "तुमचा resume घरून कामाच्या पदासाठी निवडला आहे.",
            "तुमच्या नावावर कोणत्याही कागदपत्रांशिवाय loan मंजूर आहे.",
            "तुम्हाला सरकारी भरतीतील जागेसाठी short-list केले आहे.",
            "तुमचा part-time data entry अर्ज पुढील फेरीत गेला.",
            "तुमच्या account साठी pre-approved कर्जाची मर्यादा वाढवली आहे.",
            "तुमचा interview न घेता नोकरी निश्चित झाल्याचा message आला.",
            "महिन्याला मोठे उत्पन्न देणारे remote काम उपलब्ध आहे.",
            "तुम्हाला त्वरित वैयक्तिक कर्ज देण्याची मंजुरी मिळाली आहे.",
            "तुमचा online work profile कंपनीने निवडला आहे.",
            "नवीन project साठी तुमचे नाव employee list मध्ये आले.",
            "तुमच्या खराब credit score वरही loan offer तयार आहे.",
            "तुमच्या अर्जाला guaranteed placement ची मंजुरी मिळाली.",
        ],
        [
            "joining आधी refundable deposit पाठवावा लागेल.",
            "file charge <URL> वर भरल्यावरच रक्कम release होईल.",
            "training kit घेण्यासाठी आज registration fee जमा करा.",
            "processing पूर्ण करण्यासाठी OTP <OTP> सांगा.",
            "तुमची नियुक्ती पक्की करण्यासाठी <PHONE> वर पैसे पाठवा.",
            "loan सुरू करण्याआधी insurance fee भरणे बंधनकारक आहे.",
            "मुलाखत शुल्क भरताच offer letter मिळेल.",
            "या link वर bank तपशील दिल्यावर मंजुरी पूर्ण होईल.",
            "security amount दिला नाही तर जागा दुसऱ्याला देऊ.",
            "पगार खाते उघडण्यासाठी card PIN verify करा.",
            "कर्जाचा पहिला हप्ता आगाऊ भरून कागदपत्रे मिळवा.",
            "ताबडतोब form भरा; उशीर झाल्यास offer रद्द होईल.",
        ],
        75,
    ),
    (
        "Electricity and delivery scams",
        "spam",
        [
            "तुमच्या meter वर थकबाकीची नोंद आल्याने वीज जोडणी थांबेल.",
            "तुमचे parcel पत्त्यातील त्रुटीमुळे depot मध्ये थांबले आहे.",
            "आज रात्री electricity service बंद होण्याची सूचना आली.",
            "courier परत पाठवण्याची प्रक्रिया सुरू झाली आहे.",
            "तुमच्या घरच्या meter चे bill pending दाखवत आहे.",
            "तुमचे online order customs तपासणीसाठी रोखले आहे.",
            "वीज बिलात अनियमितता आढळल्याचा alert तुमच्या नावावर आहे.",
            "delivery साठी दिलेला address अपूर्ण नोंदला गेला आहे.",
            "तुमची power connection request मंजूर होण्याआधी शुल्क बाकी आहे.",
            "parcel पुन्हा पाठवण्याची शेवटची वेळ आज आहे.",
            "electricity subsidy चा दावा तुमच्या account साठी pending आहे.",
            "delivery agent ला तुमचा पत्ता पुन्हा verify करावा लागेल.",
        ],
        [
            "दंड टाळण्यासाठी payment link <URL> उघडा.",
            "छोटे redelivery शुल्क भरल्याशिवाय parcel मिळणार नाही.",
            "तक्रार थांबवण्यासाठी <PHONE> वर लगेच पैसे भरा.",
            "वीज सुरू ठेवण्यासाठी bank तपशील message करा.",
            "पत्ता तपासण्याच्या नावाखाली आलेला OTP <OTP> द्या.",
            "आधी service charge भरून तुमची booking सोडवा.",
            "रक्कम जमा केल्यावरच courier पुढे पाठवू.",
            "थकबाकी भरण्यासाठी हा अनोळखी QR scan करा.",
            "connection तोडण्यापूर्वी आजच <URL> वर sign in करा.",
            "release fee भरली की parcel तुमच्याकडे येईल.",
            "तुमचे account details पाठवल्यावर subsidy जमा होईल.",
            "कागदपत्रे पाहण्यासाठी link उघडा आणि कार्ड माहिती भरा.",
        ],
        72,
    ),
    (
        "Genuine personal messages",
        "ham",
        [
            "मी बाजारातून निघालो आहे; घरी पोहोचायला थोडा वेळ लागेल.",
            "आज संध्याकाळी आपण स्टेशनजवळ भेटूया का?",
            "आईने डबा स्वयंपाकघरात ठेवला आहे, विसरू नकोस.",
            "कालचा वर्गाचा फोटो मला पुन्हा पाठवशील का?",
            "पाऊस सुरू झाला आहे, बाहेर पडताना छत्री घे.",
            "माझी बस उशिरा आहे; मी पोहोचल्यावर कळवतो.",
            "सुट्टीत गावाला जायचे ठरले तर मला आधी सांग.",
            "तुझी वही माझ्याकडे आहे; उद्या परत आणतो.",
            "आज संध्याकाळी घरच्या सगळ्यांनी एकत्र जेवायचे आहे.",
            "मी डॉक्टरांकडून परत येताना औषध घेऊन येतो.",
            "उद्याच्या कार्यक्रमासाठी गाणी निवडून ठेवली आहेत.",
            "तुला वेळ मिळाला की मला फोन कर, घाई नाही.",
            "आपल्या सोसायटीच्या मैदानात मुले खेळत आहेत.",
            "दुपारचे जेवण फ्रिजमध्ये आहे, गरम करून घे.",
            "Aaj thoda late hoil, ghari pohachlyavar message karto.",
            "Tu pustak gheun ye, library madhye parat dyaycha aahe.",
            "आईला बाजारात भेटलो, ती संध्याकाळी घरी येईल.",
            "उद्या सकाळी लवकर निघायचे आहे म्हणून alarm लाव.",
        ],
        [
            "तू मोकळा झालास की उत्तर दे.",
            "मी रस्त्यात आहे, काळजी करू नकोस.",
            "काही आणायचे असेल तर सांग.",
            "सगळे ठरल्यावर group वर लिहितो.",
            "चहा झाल्यावर आपण निघू.",
            "पोहचल्यानंतर दाराची किल्ली खाली ठेव.",
            "वेळ बदलली तर मला कळव.",
            "आजचा दिवस शांतपणे जाऊ दे.",
            "उरलेले काम आपण उद्या करू.",
            "तुझी वाट पाहतोय, निवांत ये.",
            "घरी गेल्यावर कपडे वाळत टाक.",
            "उशीर झाला तरी काही हरकत नाही.",
        ],
        120,
    ),
    (
        "Genuine bank notifications",
        "ham",
        [
            "तुमच्या बचत खात्यातील आजचा जमा व्यवहार पूर्ण झाला.",
            "तुमच्या debit card ने केलेली खरेदी नोंदवली आहे.",
            "या महिन्याचे bank statement mobile app मध्ये उपलब्ध आहे.",
            "तुमचा UPI व्यवहार यशस्वी झाला आणि पावती तयार आहे.",
            "Recurring deposit चा नियोजित हप्ता खात्यातून वजा झाला.",
            "तुमच्या खात्यावर व्याज जमा झाल्याची नोंद दिसेल.",
            "तुमच्या नवीन cheque book ची विनंती शाखेत नोंदली आहे.",
            "ATM मधून केलेल्या cash withdrawal ची पावती जतन झाली.",
            "तुमच्या खात्यातून भरलेले घराचे bill यशस्वी झाले.",
            "तुमच्या card ची renewal request प्रक्रिया सुरू झाली.",
            "तुमची passbook update करण्यासाठी शाखेची वेळ बदलली आहे.",
            "आजच्या account balance मध्ये पगाराची जमा रक्कम दिसते.",
            "तुमच्या standing instruction नुसार विम्याचा हप्ता भरला.",
            "बँकेच्या app मध्ये नवीन खाते विवरण डाउनलोडसाठी ठेवले आहे.",
            "तुमच्या cheque deposit ची clearing पूर्ण झाली.",
            "तुमच्या debit card ची delivery request नोंदवली आहे.",
            "शाखेतील ग्राहक सेवा वेळापत्रक अधिकृत app वर बदलले आहे.",
            "तुमच्या खात्यातील पैसे काढण्याची पावती तयार आहे.",
        ],
        [
            "तपशील अधिकृत app मध्ये पाहू शकता.",
            "हा बदल तुम्ही केला नसेल तर नेहमीच्या शाखेशी संपर्क करा.",
            "पावती तुमच्या नोंदणीकृत app मध्ये उपलब्ध आहे.",
            "कृपया statement तपासून नोंदी स्वतः जुळवा.",
            "या संदेशाला उत्तर देण्याची गरज नाही.",
            "तुमची विनंती शाखेच्या कामकाजाच्या दिवशी पूर्ण होईल.",
            "मदत हवी असल्यास कार्डवरील अधिकृत क्रमांक वापरा.",
            "नोंदवहीत व्यवहाराची वेळ आणि रक्कम दिसेल.",
            "तुमचे खाते सुरक्षित ठेवण्यासाठी PIN कोणाशीही share करू नका.",
            "बँक कर्मचारी फोनवर OTP विचारत नाहीत.",
            "अधिकृत सूचना app च्या inbox मध्येही पाठवली आहे.",
            "तुमची पावती ईमेलमध्ये जतन करून ठेवा.",
        ],
        120,
    ),
    (
        "Genuine OTP messages",
        "ham",
        [
            "तुमच्या app sign-in साठी one-time code <OTP> तयार झाला आहे.",
            "पासवर्ड बदलण्याची विनंती आली; confirmation code <OTP> आहे.",
            "तुमच्या खरेदीची पुष्टी करण्यासाठी OTP <OTP> वापरा.",
            "तुमचा login code <OTP> काही मिनिटांनी expire होईल.",
            "तुम्ही मागितलेला verification number <OTP> तयार आहे.",
            "नवीन device नोंदणीसाठी code <OTP> पाठवला आहे.",
            "तुमचा account recovery OTP <OTP> आहे.",
            "तुमच्या सुरक्षित sign-in साठी code <OTP> पाठवला.",
            "तुमच्या आरक्षणाच्या पुष्टीसाठी OTP <OTP> मिळाला आहे.",
            "खाते उघडण्याच्या विनंतीसाठी confirmation code <OTP> आहे.",
            "App मध्ये केलेल्या बदलाची खात्री करण्यासाठी OTP <OTP> वापरा.",
            "तुमची ओळख पडताळण्याचा code <OTP> थोड्याच वेळासाठी वैध आहे.",
            "तुमच्या login प्रयत्नासाठी सुरक्षा क्रमांक <OTP> पाठवला.",
            "तुमचा password reset code <OTP> तयार आहे.",
            "नोंदणी पूर्ण करण्यासाठी one-time password <OTP> वापरा.",
            "तुमच्या booking साठी आलेला OTP <OTP> फक्त तुमच्यासाठी आहे.",
            "तुमच्या विनंतीचा security code <OTP> message केला आहे.",
            "तुम्ही सुरू केलेल्या sign-in ची पुष्टी करण्यासाठी <OTP> वापरा.",
        ],
        [
            "तो कोणालाही सांगू नका; support सुद्धा तो मागणार नाही.",
            "ही विनंती तुम्ही केली नसेल तर code वापरू नका.",
            "वेळ संपल्यावर नव्या code साठी app उघडा.",
            "code फक्त अधिकृत app मध्येच टाका.",
            "कोणालाही फोनवर हा क्रमांक सांगू नका.",
            "तुम्ही प्रयत्न केला नसेल तर संदेश दुर्लक्षित करा.",
            "व्यवहाराशी जुळत नसेल तर पावती तपासा.",
            "हा संदेश फक्त माहितीकरिता पाठवला आहे.",
            "सुरक्षेसाठी तुमचा password वेगळा ठेवा.",
            "पुन्हा code मागण्याआधी काही क्षण थांबा.",
            "हा क्रमांक मित्रांना forward करू नका.",
            "कृपया तुमच्या account मधील नोंद तपासा.",
        ],
        100,
    ),
    (
        "Genuine service notifications",
        "ham",
        [
            "तुमची बस आज नेहमीच्या थांब्यावरून काही मिनिटांनी सुटेल.",
            "पाणीपुरवठा दुरुस्तीसाठी उद्या सकाळी थोडा वेळ थांबेल.",
            "तुमच्या पुस्तकाची library return date पुढील आठवड्यापर्यंत वाढली.",
            "तुमच्या परिसरातील इंटरनेट सेवा नियोजित दुरुस्तीमुळे मंद असेल.",
            "तुमची डॉक्टरांची भेट गुरुवारी दुपारी निश्चित झाली आहे.",
            "मोबाईल recharge पूर्ण झाला; validity अधिकृत app मध्ये दिसते.",
            "कचरा गोळा करणारी गाडी आज लवकर येणार आहे.",
            "रेल्वे platform बदलल्याची सूचना station board वर लावली आहे.",
            "तुमच्या तक्रारीची नोंद झाली; उत्तर तयार झाल्यावर कळवू.",
            "शाळेची पालकसभा शनिवारी सकाळी होणार आहे.",
            "तुमची online appointment यशस्वीपणे रद्द झाली.",
            "तुमचे पुस्तक courier साठी स्वीकारले; tracking app मध्ये दिसेल.",
            "मोबाईल tower चे काम रात्री पूर्ण होण्याची अपेक्षा आहे.",
            "उद्यान उद्या स्वच्छतेसाठी बंद राहील.",
            "तुमचा बस पास renew झाला आहे; पावती app मध्ये मिळेल.",
            "परीक्षेचे वेळापत्रक notice board वर अद्ययावत केले आहे.",
            "वीज देखभालीमुळे तुमच्या रस्त्यावरील दिवे थोडावेळ बंद राहतील.",
            "तुमच्या घरपोच किराणा order ची वेळ बदलली आहे.",
            "तुमची तक्रार तपासण्यासाठी technician उद्या येईल.",
            "Aaj network maintenance aahe, seva kahi vel slow rahu shakते.",
        ],
        [
            "नवीन वेळ अधिकृत सूचना फलकावरही दिली आहे.",
            "यासाठी तुम्हाला कोणतेही वेगळे शुल्क भरावे लागणार नाही.",
            "मदतीसाठी आधी वापरत असलेल्या कार्यालयाला भेट द्या.",
            "परिवर्तनाची माहिती app मध्ये दिसेल.",
            "कृपया जुन्या वेळापत्रकाऐवजी ही वेळ लक्षात ठेवा.",
            "तुमच्या सोयीसाठी ही सूचना आधी पाठवली आहे.",
            "अडचण असल्यास नेहमीच्या service desk शी बोला.",
            "तुमच्या नोंदणीमध्ये दुसरा कोणताही बदल केलेला नाही.",
            "ही नियमित माहितीची सूचना आहे.",
            "सेवा सुरू झाल्यावर वेगळी सूचना मिळेल.",
            "receipt तुमच्या account मध्ये जतन आहे.",
            "तुमची वैयक्तिक माहिती इथे पाठवण्याची गरज नाही.",
        ],
        118,
    ),
]

TRAIN_ROMAN_MESSAGES = [
    ("spam", "Bank account fraud", "Tumcha account lock zala, unlock karayla OTP <OTP> mala pathva."),
    ("spam", "KYC fraud", "KYC ajun pending aahe; details update karayla <URL> var ja."),
    ("spam", "OTP fraud", "Tumcha refund ready aahe, release sathi code <OTP> reply kara."),
    ("spam", "Lottery and prize scams", "Lucky draw madhye tumcha number lagla, claim fee aadhi bhara."),
    ("spam", "Job and loan scams", "Work from home job pakki, registration charge aajach pathva."),
    ("spam", "Electricity and delivery scams", "Parcel hold var aahe, redelivery sathi <URL> var payment kara."),
    ("spam", "Bank account fraud", "Bank verification thambli aahe, PIN ani password call var sanga."),
    ("spam", "Job and loan scams", "Instant loan approve zala, processing amount transfer kelyavar milel."),
    ("spam", "Electricity and delivery scams", "Light bill bharla nahi asa message aahe, link var card info taka."),
    ("spam", "OTP fraud", "SIM band honar mhantat, agent la secret code <OTP> sangayla sangtat."),
    ("ham", "Genuine personal messages", "Mi ghari pohachlo ki tula phone karto, tu kalji karu nako."),
    ("ham", "Genuine personal messages", "Aaj sandhyakali apan station javal bhetuya ka?"),
    ("ham", "Genuine personal messages", "Tujhi vahini majhyakade rahili aahe, udya gheun ja."),
    ("ham", "Genuine personal messages", "Mi bazaratun yetana bhaji ani dudh gheun yeto."),
    ("ham", "Genuine bank notifications", "Tumcha bank transfer purna zala, pavati app madhye paha."),
    ("ham", "Genuine bank notifications", "Aajcha account statement app var download sathi uplabdh aahe."),
    ("ham", "Genuine OTP messages", "Tumcha login code <OTP> konala sangu naka, support suddha vicharnar nahi."),
    ("ham", "Genuine OTP messages", "Password reset sathi OTP <OTP> ala aahe; tumhi vinanti keli nasel tar durlaksh kara."),
    ("ham", "Genuine service notifications", "Bus aaj daha minute ushira sutel, thambyavar vat paha."),
    ("ham", "Genuine service notifications", "Aaj network maintenance aahe, seva kahi vel slow rahil."),
]

# These completely separate phrase banks are reserved for the final holdout.
HOLDOUT_BANKS: list[tuple[str, str, list[str], list[str], int]] = [
    (
        "OTP fraud",
        "spam",
        [
            "नवीन UPI device नोंदवण्याची विनंती आली आहे; OTP <OTP> तयार आहे.",
            "तुमच्या wallet मधील पैसे अडकले; secret code <OTP> पाठवला आहे.",
            "मोबाईलवरचा सुरक्षा क्रमांक <OTP> fraud team ला कळवायचा आहे.",
            "तुमच्या खात्यावर login रोखला; reset number <OTP> message केला.",
            "तुमची transfer cancel करण्यासाठी OTP <OTP> वापरण्याची सूचना आहे.",
            "तुमच्या SIM upgrade साठी आलेला OTP <OTP> नोंदवून घ्या.",
            "अनोळखी खरेदी थांबवण्याचा passcode <OTP> तयार झाला आहे.",
            "तुमच्या refund request ची ओळख code <OTP> ने पटवावी लागेल.",
        ],
        [
            "तो क्रमांक आम्हाला फोनवर वाचून सांगा.",
            "तपासणी लगेच पूर्ण करण्यासाठी <URL> मध्ये भरा.",
            "account सुरक्षित ठेवण्यासाठी <PHONE> वर reply करा.",
            "ते न दिल्यास तुमचा access कायमचा थांबेल.",
            "आत्ताच पाठवल्यास transaction रद्द करू.",
            "तुमच्या refund साठी हा code agent ला द्या.",
            "पडताळणी झाल्यावरच सेवा परत सुरू होईल.",
            "उशीर टाळण्यासाठी हा code message करा.",
        ],
        7,
    ),
    (
        "Bank account fraud",
        "spam",
        [
            "तुमच्या savings account साठी risk alert तयार झाला आहे.",
            "तुमच्या card वरील payment dispute अजून निकाली निघालेला नाही.",
            "तुमच्या bank profile वर access restriction लावली आहे.",
            "तुमच्या wallet ला अज्ञात transfer जोडला गेला आहे.",
            "तुमच्या खात्याच्या तपासणीत balance hold वर असल्याचे दिसते.",
            "तुमच्या online banking ची security renewal बाकी आहे.",
            "तुमच्या account मधील credit परत मिळण्याची प्रक्रिया थांबली.",
            "तुमच्या debit card साठी verification alert आला आहे.",
        ],
        [
            "PIN आणि password एका form मध्ये पाठवा.",
            "release साठी आधी processing रक्कम भरा.",
            "खाते मोकळे करण्यासाठी <URL> वर login करा.",
            "OTP <OTP> सांगितल्यावरच हा hold काढता येईल.",
            "verification officer शी <PHONE> वर बोला.",
            "आजच card details पाठवून claim पूर्ण करा.",
            "उशीर झाला तर शिल्लक जप्त होईल.",
            "आमच्या link वर account number submit करा.",
        ],
        17,
    ),
    (
        "KYC fraud",
        "spam",
        [
            "तुमचा customer record KYC renewal साठी निवडला आहे.",
            "identity verification न झाल्याने तुमचे wallet review मध्ये आहे.",
            "PAN तपशील तुमच्या bank profile शी जुळत नाहीत.",
            "Aadhaar re-check पूर्ण होईपर्यंत payment सुविधा थांबेल.",
            "तुमच्या account चे compliance update अजून बाकी आहे.",
            "तुमचे mobile banking registration नवीन नियमांनुसार अपूर्ण आहे.",
            "तुमच्या ओळखपत्रावरून आलेला update स्वीकारला गेला नाही.",
            "तुमच्या card profile साठी identity confirmation मागितले आहे.",
        ],
        [
            "ही अडचण थांबवण्यासाठी <URL> वर कागदपत्रे भरा.",
            "तुमचा secret code <OTP> आमच्या desk ला द्या.",
            "processing साठी त्वरित शुल्क जमा करा.",
            "तपशील न दिल्यास app उघडता येणार नाही.",
            "तुमची ओळख पटवण्यासाठी card PIN पाठवा.",
            "आजच account details share केल्यावर update होईल.",
            "पडताळणी सुरू करण्यासाठी <PHONE> वर call करा.",
            "विलंब शुल्क टाळण्यासाठी link उघडा.",
        ],
        17,
    ),
    (
        "Prize scams",
        "spam",
        [
            "तुमची online contest entry विजेत्यांच्या गटात आली आहे.",
            "तुमचे नाव cash reward साठी निवडले गेले आहे.",
            "तुमच्या shopping account साठी gift hamper राखला आहे.",
            "तुमच्या lottery ticket ला bonus amount मिळणार आहे.",
            "तुमच्या prize coupon वर reward मंजूर झाला आहे.",
            "तुम्हाला online lucky draw मध्ये निवडले आहे.",
            "तुमच्या account साठी gift voucher राखून ठेवला आहे.",
            "तुमच्या lottery entry ला bonus amount मंजूर झाला.",
            "तुम्हाला special contest चा विजेता घोषित केले आहे.",
        ],
        [
            "gift मिळण्याआधी courier charge द्या.",
            "नोकरी confirm करण्यासाठी deposit transfer करा.",
            "prize release करण्यासाठी tax आधी भरा.",
            "offer letter साठी registration खर्च <URL> वर पाठवा.",
            "जागा राखण्यासाठी आजच fee जमा करा.",
            "claim code <OTP> agent कडे share करा.",
            "loan चालू करण्यासाठी insurance रक्कम भरा.",
            "मंजुरी घेण्यासाठी bank माहिती link वर भरा.",
        ],
        17,
    ),
    (
        "Job and loan scams",
        "spam",
        [
            "तुमच्या profile ला घरून कामाचा offer मंजूर आहे.",
            "तुमचा job application त्वरित नियुक्तीसाठी मंजूर झाला.",
            "तुम्हाला कागदपत्रांशिवाय quick loan देण्याचा प्रस्ताव आहे.",
            "तुमचा part-time अर्ज थेट selection मध्ये गेला आहे.",
            "तुमच्या नावावर instant personal loan मंजूर झाला आहे.",
            "तुमची remote job साठी निवड झाल्याची नोंद आहे.",
            "तुमच्या resume ला interview शिवाय offer मिळाला आहे.",
            "तुमचा loan request आजच मंजूर करण्याची तयारी आहे.",
        ],
        [
            "joining आधी refundable deposit पाठवा.",
            "file charge <URL> वर जमा झाल्यावरच रक्कम release होईल.",
            "training kit घेण्यासाठी registration fee भरा.",
            "processing पूर्ण करण्यासाठी OTP <OTP> सांगा.",
            "तुमची जागा राखण्यासाठी <PHONE> वर पैसे पाठवा.",
            "loan सुरू करण्याआधी insurance fee भरणे आवश्यक आहे.",
            "offer letter साठी आधी interview fee भरा.",
            "मंजुरीसाठी bank तपशील link वर लिहा.",
        ],
        17,
    ),
    (
        "Electricity and delivery scams",
        "spam",
        [
            "तुमच्या घरच्या meter चे account billing review मध्ये आहे.",
            "तुमचे courier sorting centre मध्ये hold वर ठेवले आहे.",
            "वीज जोडणीसाठी केलेली online payment अपूर्ण दाखवते.",
            "तुमच्या parcel ची delivery पत्ता mismatch मुळे थांबली.",
            "तुमच्या bill वर service disconnection alert तयार झाला.",
            "shipment release करण्याची deadline आज नोंदली आहे.",
            "तुमच्या meter ला subsidy credit लागू झाल्याचा दावा आहे.",
            "delivery agent ला receiver verification पूर्ण करता आले नाही.",
            "वीज बिलाच्या नावाने तुमच्यासाठी refund तयार आहे.",
        ],
        [
            "connection चालू ठेवण्यासाठी <URL> वर card तपशील भरा.",
            "लहान redelivery charge लगेच पाठवा.",
            "पत्ता दुरुस्त करताना OTP <OTP> सांगा.",
            "अधिकाऱ्याशी बोलण्यासाठी <PHONE> वर पैसे भरा.",
            "रक्कम release करण्यासाठी banking password पाठवा.",
            "claim मिळवण्यासाठी account login करा.",
            "parcel सोडवण्यासाठी customs fee जमा करा.",
            "थकबाकी चुकवण्यासाठी link मधील QR scan करा.",
            "तपशील न दिल्यास order परत जाईल.",
        ],
        15,
    ),
    (
        "Genuine personal messages",
        "ham",
        [
            "मी आज पुस्तकांच्या दुकानात थांबणार आहे.",
            "आपल्या वर्गाची भेट रविवारी ठरली आहे.",
            "बाबांची तब्येत आता बरी आहे.",
            "मी तुझा charger टेबलाजवळ ठेवला.",
            "संध्याकाळच्या फेरफटक्याला येणार का?",
            "घरातल्या झाडांना पाणी घातले आहे.",
            "उद्या लवकर निघूया, रस्ता लांब आहे.",
            "मी tiffin मध्ये भाजी आणि भाकरी ठेवली.",
            "कालचे notes मिळाले, धन्यवाद.",
            "Aaj market madhun yetaana tujhya sathi phal gheun yeto.",
            "मी थोडा वेळ वाचन करतोय, नंतर call करतो.",
            "सुट्टीच्या दिवशी सगळे मावशीकडे जाणार आहेत.",
        ],
        [
            "तुला जमले तर वेळ कळव.",
            "परतताना आपण बोलू.",
            "काही लागले तर घरी फोन कर.",
            "नाही जमले तरी काळजी करू नको.",
            "मी पोहोचलो की निरोप देतो.",
            "बाकीचे आपण भेटल्यावर ठरवू.",
            "पिशवी दाराजवळ ठेवली आहे.",
            "तू निवांतपणे ये.",
            "आज कोणतेही काम घाईचे नाही.",
            "आपण दोघे नंतर ठरवू.",
            "मुलांना सोबत घेऊन ये.",
            "मी घरातच थांबतो.",
        ],
        15,
    ),
    (
        "Genuine bank notifications",
        "ham",
        [
            "तुमच्या खात्यातील आजचा transfer पूर्ण झाला आहे.",
            "तुमच्या card वरची खरेदीची पावती तयार आहे.",
            "बचत खात्याचे मासिक विवरण app मध्ये ठेवले आहे.",
            "तुमचा deposit हप्ता खात्यात जमा झाला आहे.",
            "तुमच्या cheque ची रक्कम खात्यात जमा झाली.",
            "तुमच्या bill payment ची नोंद पूर्ण झाली आहे.",
            "तुमच्या card renewal साठी विनंती नोंदवली.",
            "तुमच्या खात्यावरील व्याजाची नोंद तयार आहे.",
            "आजच्या ATM व्यवहाराची माहिती statement मध्ये दिसेल.",
            "तुमच्या bank app ची service window उद्या बदलेल.",
            "तुमचा UPI payment receipt डाउनलोडसाठी तयार आहे.",
            "तुमच्या खात्यातून नियोजित installment वजा झाला.",
        ],
        [
            "पावती अधिकृत app मधून पाहा.",
            "ही नोंद तुम्ही ओळखत नसाल तर शाखेत विचारा.",
            "कोणालाही OTP किंवा PIN देऊ नका.",
            "या नियमित सूचनेसाठी उत्तर पाठवू नका.",
            "मदत हवी असल्यास card वरील नंबर वापरा.",
            "तपशील तुमच्या नेहमीच्या statement मध्ये आहेत.",
            "बँक तुमच्याकडून phone वर password मागत नाही.",
            "नोंदी जुळवून पावती जतन करा.",
            "सेवा app मध्ये सुरूच राहील.",
            "तुम्ही कोणतीही link उघडण्याची गरज नाही.",
            "हा संदेश फक्त transaction update आहे.",
            "शाखेच्या वेळेत अधिक माहिती मिळेल.",
        ],
        25,
    ),
    (
        "Genuine OTP messages",
        "ham",
        [
            "तुम्ही मागितलेला sign-in code <OTP> आता तयार आहे.",
            "तुमच्या password reset विनंतीसाठी OTP <OTP> पाठवला.",
            "तुमच्या online booking ची पुष्टी code <OTP> ने करा.",
            "तुमच्या app मध्ये login करण्यासाठी <OTP> आला आहे.",
            "नवीन device जोडण्याचा code <OTP> पाठवला आहे.",
            "तुमच्या profile मधील बदलासाठी confirmation <OTP> आहे.",
            "तुमच्या खरेदीची पुष्टी करण्याचा OTP <OTP> आहे.",
            "तुमच्या account recovery साठी security code <OTP> मिळाला.",
            "तुमचा one-time password <OTP> काही वेळाने निष्क्रिय होईल.",
            "तुम्ही सुरू केलेल्या विनंतीचा code <OTP> आहे.",
            "तुमच्या login प्रयत्नासाठी confirmation क्रमांक <OTP> आहे.",
            "तुमच्या नोंदणीची पुष्टी करणारा code <OTP> तयार आहे.",
        ],
        [
            "तो फक्त अधिकृत app मध्ये वापरा.",
            "तो code कोणालाही सांगू नका.",
            "तुम्ही विनंती केली नसेल तर दुर्लक्ष करा.",
            "support कर्मचारी कधीही हा code मागणार नाही.",
            "वेळ संपल्यावर पुन्हा विनंती करा.",
            "हा message forward करू नका.",
            "तुमची विनंती नसेल तर account तपासा.",
            "कृपया सुरक्षिततेसाठी PIN share करू नका.",
            "code फक्त एकदाच वापरता येईल.",
            "सुरक्षिततेची सूचना app मध्येही मिळेल.",
            "त्यासाठी कुणाला पैसे देण्याची गरज नाही.",
            "तुमचा password स्वतंत्र आणि गोपनीय ठेवा.",
        ],
        25,
    ),
    (
        "Genuine service notifications",
        "ham",
        [
            "तुमच्या परिसरातील पाणीपुरवठा दुपारी पुन्हा सुरू होईल.",
            "तुमच्या प्रवासाची बस पंधरा मिनिटांनी उशिरा आहे.",
            "लायब्ररीत घेतलेल्या पुस्तकाची मुदत वाढवली आहे.",
            "तुमची तपासणीची भेट पुढील मंगळवारी निश्चित झाली.",
            "इंटरनेटवरील नियोजित देखभाल पहाटे पूर्ण होईल.",
            "तुमचा mobile recharge यशस्वी झाला आहे.",
            "कचरा उचलण्याची गाडी उद्या नेहमीच्या वेळी येईल.",
            "रेल्वेचा डबा क्रमांक तिकीटावर अद्ययावत केला आहे.",
            "तुमच्या service request ला तंत्रज्ञ नेमला आहे.",
            "शाळेची सुट्टी उद्या जाहीर केली आहे.",
            "तुमचे appointment विनंतीनुसार पुढे ढकलले आहे.",
            "पुस्तकाची home delivery आज दुपारी येईल.",
            "रस्त्यावरील दिवे दुरुस्त केल्यानंतर सुरू केले जातील.",
            "तुमच्या बस पासची मुदत पुढील महिन्यापर्यंत आहे.",
            "उद्यानाचा प्रवेश सकाळी सहा वाजता सुरू होईल.",
            "आज परिसरात वीज देखभालीचे काम चालू आहे.",
            "तुमच्या तक्रारीला उत्तर app मध्ये जोडले आहे.",
            "Aaj clinic chi appointment ardha taas pudhe geli aahe.",
            "तुमच्या parcel ची delivery वेळ उद्या सकाळी आहे.",
            "जुन्या वेळापत्रकाऐवजी नवे timetable लागू झाले.",
            "नगरपालिका कार्यालयाची खिडकी आज दुपारी बंद राहील.",
            "तुमच्या परिसरात रस्त्याचे काम सुरू असल्याची सूचना आहे.",
            "पुस्तक परत केल्याची नोंद library मध्ये झाली.",
            "तुमची online class link शाळेच्या portal मध्ये आहे.",
            "घरपोच गॅसची booking उद्या पूर्ण होईल.",
        ],
        [
            "अधिकृत सूचना फलकावरही बदल दिला आहे.",
            "यासाठी कोणतेही अतिरिक्त शुल्क आकारलेले नाही.",
            "वेळ बदलल्यास नेहमीच्या क्रमांकावर कळवू.",
            "तुमच्या नोंदणीत दुसरा बदल नाही.",
            "ही माहिती app मध्ये तपासता येईल.",
            "तुम्हाला पुन्हा अर्ज करण्याची गरज नाही.",
            "कृपया येण्यापूर्वी वेळापत्रक पाहा.",
            "मदत हवी असल्यास कार्यालयात विचारा.",
            "तुमची सेवा नियोजितप्रमाणे सुरू राहील.",
            "सध्याच्या सूचनेची पावती जतन करून ठेवा.",
            "नवीन वेळ तुमच्या booking मध्ये दिसेल.",
            "हा संदेश फक्त माहितीकरिता आहे.",
            "दुरुस्ती पूर्ण झाल्यावर सेवा पूर्ववत होईल.",
            "कृपया यासाठी कोणताही OTP देऊ नका.",
            "app मध्ये उपलब्ध असलेल्या पावतीचा वापर करा.",
            "तुम्ही तुमच्या नेहमीच्या वेळेला येऊ शकता.",
            "या सूचनेसाठी उत्तर पाठवण्याची गरज नाही.",
            "पुढील अपडेट मिळाल्यावर कळवले जाईल.",
            "तुमच्या परिसरातील सर्व ग्राहकांसाठी ही सूचना आहे.",
            "काही अडचण असल्यास स्थानिक कार्यालयात जा.",
            "आजच्या कार्यक्रमात प्रवेश विनामूल्य आहे.",
            "तुमचा क्रमांक न बदलता ही सेवा चालू राहील.",
            "कर्मचारी ओळखपत्र दाखवूनच घरी येतील.",
            "अधिकृत app मध्येही याच वेळेची नोंद आहे.",
            "कृपया जुनी पावती सोबत ठेवा.",
        ],
        25,
    ),
]

HOLDOUT_ROMAN_MESSAGES = [
    ("spam", "OTP fraud", "Tumcha wallet payment adakla aahe, refund sathi secret code <OTP> agent la dya."),
    ("spam", "Bank account fraud", "Account madhun anolakhi debit zala, thambvayla card PIN link var bhara."),
    ("spam", "KYC fraud", "Aadhaar verify nasel tar banking band hoil, ata details <URL> var taka."),
    ("spam", "Prize scams", "Tumhi online contest jinkla, gift sodvayla courier kharcha pathva."),
    ("spam", "Job and loan scams", "Nokri sathi selection zala, offer letter aadhi deposit bharava lagel."),
    ("spam", "Electricity and delivery scams", "Meter cut honyadhi bill payment ya navin link var kara."),
    ("spam", "OTP fraud", "Tumcha account reset karnyasathi code <OTP> phone var vachun sanga."),
    ("spam", "Bank account fraud", "Refund claim thambla aahe, bank password reply kela tar release hoil."),
    ("spam", "Prize scams", "Lucky customer mhanun nivad zali, prize tax pahile bharun taka."),
    ("spam", "Job and loan scams", "Quick loan sathi kagadpatra nako, fakta processing fee online bhara."),
    ("ham", "Genuine personal messages", "Aai ghari aali ki mala kalav, mi bazarat thamblo aahe."),
    ("ham", "Genuine personal messages", "Kalcha match khup chan hota, pudhcha ravivari parat pahu."),
    ("ham", "Genuine personal messages", "Mala pustak milala, vachun zalyavar parat dein."),
    ("ham", "Genuine personal messages", "Aaj office madhun lavkar sutnar, ghari yetana phone karto."),
    ("ham", "Genuine bank notifications", "Tumcha deposit jama zala aahe, statement madhye nond paha."),
    ("ham", "Genuine bank notifications", "Card payment purna zala, receipt banking app madhye thevli aahe."),
    ("ham", "Genuine OTP messages", "Login sathi code <OTP> ala aahe, konalahi share karu naka."),
    ("ham", "Genuine OTP messages", "Tumhi password reset magitla nasel tar ha OTP vapru naka."),
    ("ham", "Genuine service notifications", "Panyachi line durust hot aahe, sandhyakali puravatha suru hoil."),
    ("ham", "Genuine service notifications", "Clinic chi appointment udya sakali aahe, report sobat ana."),
]


def _norm(text: str) -> str:
    return " ".join(unicodedata.normalize("NFC", text).casefold().split())


def _read_csv(path: Path) -> list[dict[str, str]]:
    with path.open(encoding="utf-8-sig", newline="") as stream:
        reader = csv.DictReader(stream)
        if not {"text", "label"}.issubset(reader.fieldnames or []):
            raise ValueError(f"{path} must have text and label columns.")
        return [
            {"text": (row.get("text") or "").strip(), "label": (row.get("label") or "").strip().casefold()}
            for row in reader
        ]


def _source_template_representatives() -> list[dict[str, Any]]:
    with SOURCE_PATH.open(encoding="utf-8-sig", newline="") as stream:
        rows = list(csv.DictReader(stream))
    expected = {"text", "label", "category", "script", "template_id", "split"}
    if not rows or not expected.issubset(rows[0]):
        raise ValueError("Existing Marathi source dataset is missing expected fields.")
    representatives: dict[str, dict[str, Any]] = {}
    for row in rows:
        if row["split"] != "train":
            continue
        representatives.setdefault(
            row["template_id"],
            {
                "text": row["text"].strip(),
                "label": row["label"].strip().casefold(),
                "category": row["category"],
                "script": row["script"],
                "source": "marathi_sms_spam.csv:train_template_representative",
                "template_key": f"existing_template_{row['template_id']}",
                "group_key": f"existing_template_{row['template_id']}",
                "synthetic": True,
            },
        )
    return list(representatives.values())


class NearDuplicateIndex:
    def __init__(self, texts: list[str]) -> None:
        self.entries: list[tuple[str, set[str]]] = []
        self.seen: set[str] = set()
        for text in texts:
            self.add(text)

    @staticmethod
    def _grams(text: str) -> set[str]:
        padded = f"  {text}  "
        return {padded[index : index + 3] for index in range(len(padded) - 2)}

    def add(self, text: str) -> None:
        normalized = _norm(text)
        if normalized and normalized not in self.seen:
            self.entries.append((normalized, self._grams(normalized)))
            self.seen.add(normalized)

    def contains(self, candidate: str) -> bool:
        candidate_norm = _norm(candidate)
        if not candidate_norm or candidate_norm in self.seen:
            return True
        candidate_grams = self._grams(candidate_norm)
        candidate_length = len(candidate_norm)
        for prior_norm, prior_grams in self.entries:
            prior_length = len(prior_norm)
            if abs(candidate_length - prior_length) > max(
                12, int(max(candidate_length, prior_length) * 0.22)
            ):
                continue
            intersection = len(candidate_grams & prior_grams)
            union = len(candidate_grams) + len(prior_grams) - intersection
            if union == 0 or intersection / union < 0.35:
                continue
            matcher = SequenceMatcher(
                None, candidate_norm, prior_norm, autojunk=False
            )
            if (
                matcher.quick_ratio() >= NEAR_DUPLICATE_LIMIT
                and matcher.ratio() >= NEAR_DUPLICATE_LIMIT
            ):
                return True
        return False


def _make_examples(
    banks: list[tuple[str, str, list[str], list[str], int]],
    duplicate_index: NearDuplicateIndex,
    rng: random.Random,
    partition: str,
) -> list[dict[str, Any]]:
    results: list[dict[str, Any]] = []
    for category, label, openings, continuations, count in banks:
        combinations = list(product(range(len(openings)), range(len(continuations))))
        rng.shuffle(combinations)
        accepted = 0
        opener_counts: Counter[int] = Counter()
        continuation_counts: Counter[int] = Counter()
        for opener_index, continuation_index in combinations:
            if opener_counts[opener_index] >= 12 or continuation_counts[continuation_index] >= 12:
                continue
            text = f"{openings[opener_index]} {continuations[continuation_index]}"
            if duplicate_index.contains(text):
                continue
            template_key = (
                f"{partition}:{category}:{opener_index}:{continuation_index}"
            )
            results.append(
                {
                    "text": text,
                    "label": label,
                    "category": category,
                    "script": "roman" if not any("\u0900" <= char <= "\u097f" for char in text) else "devanagari_or_mixed",
                    "source": f"synthetic_{partition}",
                    "template_key": template_key,
                    "group_key": (
                        f"{partition}:{category}:opening_{opener_index}"
                    ),
                    "synthetic": True,
                }
            )
            duplicate_index.add(text)
            opener_counts[opener_index] += 1
            continuation_counts[continuation_index] += 1
            accepted += 1
            if accepted == count:
                break
        if accepted != count:
            raise RuntimeError(
                f"Could create only {accepted}/{count} {partition} messages for {category}; "
                "add more distinct phrasing instead of relaxing duplicate checks."
            )
    return results


def _write_rows(path: Path, rows: list[dict[str, Any]]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w", encoding="utf-8", newline="") as stream:
        writer = csv.DictWriter(
            stream, fieldnames=COLUMNS, extrasaction="ignore"
        )
        writer.writeheader()
        writer.writerows(rows)


def _metadata(
    dataset_name: str,
    rows: list[dict[str, Any]],
    generated_rows: list[dict[str, Any]],
    split_description: str,
) -> dict[str, Any]:
    return {
        "dataset_name": dataset_name,
        "dataset_type": "synthetic and previously curated Marathi spam/ham messages",
        "synthetic_notice": (
            "Most rows are synthetic or come from a prior template-generated "
            "source. Labels describe dataset spam/ham, not verified fraud."
        ),
        "split_description": split_description,
        "columns": COLUMNS,
        "row_count": len(rows),
        "label_counts": dict(Counter(row["label"] for row in rows)),
        "category_counts_for_new_synthetic_rows": dict(
            sorted(Counter(row["category"] for row in generated_rows).items())
        ),
        "synthetic_row_count": sum(bool(row.get("synthetic")) for row in rows),
        "distinct_generated_template_compositions": len(
            {row["template_key"] for row in generated_rows}
        ),
        "row_group_keys": [
            row["group_key"]
            for row in rows
        ],
        "near_duplicate_definition": (
            f"normalized-text SequenceMatcher ratio >= {NEAR_DUPLICATE_LIMIT}; "
            "checked within each dataset and across train/holdout."
        ),
        "generated_examples": [
            {
                "category": row["category"],
                "label": row["label"],
                "template_key": row["template_key"],
                "group_key": row["group_key"],
                "text": row["text"],
            }
            for row in generated_rows
        ],
        "privacy_note": (
            "Added examples use placeholders rather than real phone numbers, "
            "OTP values, account numbers, or personal identifiers."
        ),
    }


def main() -> None:
    rng = random.Random(SEED)
    original_rows = _read_csv(SMALL_PATH)
    source_rows = _source_template_representatives()
    if len(original_rows) != 24 or not source_rows:
        raise ValueError(
            f"Expected 24 original and at least one source-template row; got "
            f"{len(original_rows)} and {len(source_rows)}."
        )

    original_records = [
        {
            "text": row["text"],
            "label": row["label"],
            "category": "original_practice",
            "script": "unspecified",
            "source": "marathi_sms_test_small.csv",
            "template_key": f"original_{index}",
            "group_key": f"original:{index}",
            "synthetic": False,
        }
        for index, row in enumerate(original_rows)
    ]
    duplicate_index = NearDuplicateIndex(
        [row["text"] for row in original_records]
    )
    retained_source_rows: list[dict[str, Any]] = []
    excluded_source_near_duplicates = 0
    for row in source_rows:
        if duplicate_index.contains(row["text"]):
            excluded_source_near_duplicates += 1
            continue
        retained_source_rows.append(row)
        duplicate_index.add(row["text"])
    train_base = original_records + retained_source_rows
    train_counts = Counter(row["label"] for row in train_base)
    target_generated = {
        "spam": 500 - train_counts["spam"],
        "ham": 500 - train_counts["ham"],
    }
    if min(target_generated.values()) < 0:
        raise ValueError("The selected source rows exceed the requested class balance.")
    extra_train = [
        {
            "text": text,
            "label": label,
            "category": category,
            "script": "roman",
            "source": "synthetic_train_roman",
            "template_key": f"train:roman:{index}",
            "group_key": f"train:roman:{index}",
            "synthetic": True,
        }
        for index, (label, category, text) in enumerate(TRAIN_ROMAN_MESSAGES)
    ]
    extra_train_counts = Counter(row["label"] for row in extra_train)
    for row in extra_train:
        if duplicate_index.contains(row["text"]):
            raise ValueError(
                f"Romanized training example is a duplicate: {row['text']}"
            )
        duplicate_index.add(row["text"])
    target_for_banks = {
        label: count - extra_train_counts[label]
        for label, count in target_generated.items()
    }
    if min(target_for_banks.values()) < 0:
        raise ValueError("Too many explicit Romanized messages for the target class counts.")
    remaining = dict(target_for_banks)
    allocations: list[tuple[str, str, list[str], list[str], int]] = []
    category_banks = [bank for bank in TRAIN_BANKS]
    for index, (category, label, openings, continuations, _) in enumerate(category_banks):
        later_same_label = sum(
            1 for other in category_banks[index + 1 :] if other[1] == label
        )
        count = (
            remaining[label]
            if later_same_label == 0
            else target_for_banks[label] // sum(
                1 for other in category_banks if other[1] == label
            )
        )
        remaining[label] -= count
        allocations.append((category, label, openings, continuations, count))

    generated_bank_rows = _make_examples(
        allocations, duplicate_index, rng, "train"
    )
    generated_train = extra_train + generated_bank_rows
    train_rows = train_base + generated_train
    if len(train_rows) != 1000 or Counter(row["label"] for row in train_rows) != {
        "spam": 500,
        "ham": 500,
    }:
        raise ValueError("Training data must contain 1,000 rows, balanced 500/500.")

    extra_holdout = [
        {
            "text": text,
            "label": label,
            "category": category,
            "script": "roman",
            "source": "synthetic_holdout_roman",
            "template_key": f"holdout:roman:{index}",
            "group_key": f"holdout:roman:{index}",
            "synthetic": True,
        }
        for index, (label, category, text) in enumerate(HOLDOUT_ROMAN_MESSAGES)
    ]
    for row in extra_holdout:
        if duplicate_index.contains(row["text"]):
            raise ValueError(
                f"Romanized holdout example overlaps training or holdout: {row['text']}"
            )
        duplicate_index.add(row["text"])

    holdout_allocations = [
        (category, label, openings, continuations, count)
        for category, label, openings, continuations, count in HOLDOUT_BANKS
    ]
    generated_holdout_banks = _make_examples(
        holdout_allocations, duplicate_index, rng, "holdout"
    )
    generated_holdout = extra_holdout + generated_holdout_banks
    holdout_rows = generated_holdout
    if len(holdout_rows) != 200 or Counter(
        row["label"] for row in holdout_rows
    ) != {"spam": 100, "ham": 100}:
        raise ValueError("Holdout must contain 200 rows, balanced 100/100.")

    _write_rows(TRAIN_PATH, train_rows)
    _write_rows(HOLDOUT_PATH, holdout_rows)
    train_metadata = _metadata(
        TRAIN_PATH.name,
        train_rows,
        generated_train,
        (
            "Training corpus: includes only the 24-row practice dataset, one "
            "representative per template from the existing source train split, "
            "and new generated examples. No validation/test source rows reused."
        ),
    )
    train_metadata["source_rows"] = {
        "original_practice": len(original_records),
        "existing_source_train_template_representatives": len(
            retained_source_rows
        ),
        "near_duplicate_source_rows_excluded": excluded_source_near_duplicates,
        "new_synthetic": len(generated_train),
    }
    holdout_metadata = _metadata(
        HOLDOUT_PATH.name,
        holdout_rows,
        generated_holdout,
        (
            "Synthetic final evaluation set; generated with a separate phrase "
            "bank and unique opening/continuation compositions absent from training."
        ),
    )
    holdout_metadata["source_rows"] = {
        "new_synthetic": len(generated_holdout)
    }
    TRAIN_META_PATH.write_text(
        json.dumps(train_metadata, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    HOLDOUT_META_PATH.write_text(
        json.dumps(holdout_metadata, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    print(f"Training CSV: {TRAIN_PATH}")
    print(f"Training metadata: {TRAIN_META_PATH}")
    print(f"Training rows: {len(train_rows)}; labels: {dict(Counter(r['label'] for r in train_rows))}")
    print(f"Holdout CSV: {HOLDOUT_PATH}")
    print(f"Holdout metadata: {HOLDOUT_META_PATH}")
    print(f"Holdout rows: {len(holdout_rows)}; labels: {dict(Counter(r['label'] for r in holdout_rows))}")
    print(
        "New synthetic rows: "
        f"training={len(generated_train)}, holdout={len(generated_holdout)}"
    )


if __name__ == "__main__":
    main()
