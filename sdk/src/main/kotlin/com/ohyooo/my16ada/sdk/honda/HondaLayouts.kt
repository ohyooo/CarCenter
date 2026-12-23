
package com.ohyooo.my16ada.sdk.honda


internal val hondaLayouts = mapOf(
    "HondaConfig" to "updateTiming=Int,updateDistance=Int,extraType=Int,mapVersion=String,notifications=HondaNotifications",
    "HondaLocation" to "accuracy=Int,latitude=Double,longitude=Double,altitude=Double,bearing=Float,speed=Float," +
        "countryCode=String,address=String,roadAttribute=Int,countrySubdivisionCode=String,mapCode=String," +
        "speedLimit=Float,lane=Int,roadWidth=Int,stringExtra=String,intExtra=Int,floatExtra=Float,doubleExtra=Double",
    "HondaZone" to "id=String,rawOffset=Int"
)

internal val notificationKeys = listOf(
    "location", "timeZone", "countryCode", "address", "roadAttribute", "subdivisionCode", "mapCode"
)
