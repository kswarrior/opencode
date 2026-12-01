.class public Lorg/levimc/launcher/ui/activities/KsBackClickListener;
.super Ljava/lang/Object;
.source "KsBackClickListener.java"


# interfaces
.implements Landroid/view/View$OnClickListener;


# instance fields
.field private final activity:Landroidx/activity/ComponentActivity;


# direct methods
.method public constructor <init>(Landroidx/activity/ComponentActivity;)V
    .locals 0

    .line 1
    invoke-direct {p0}, Ljava/lang/Object;-><init>()V

    .line 2
    .line 3
    iput-object p1, p0, Lorg/levimc/launcher/ui/activities/KsBackClickListener;->activity:Landroidx/activity/ComponentActivity;

    .line 4
    .line 5
    return-void
.end method


# virtual methods
.method public onClick(Landroid/view/View;)V
    .locals 1

    .line 1
    iget-object v0, p0, Lorg/levimc/launcher/ui/activities/KsBackClickListener;->activity:Landroidx/activity/ComponentActivity;

    .line 2
    .line 3
    invoke-virtual {v0}, Landroidx/activity/ComponentActivity;->getOnBackPressedDispatcher()Landroidx/activity/OnBackPressedDispatcher;

    move-result-object v0

    .line 4
    .line 5
    iget-object v0, v0, Landroidx/activity/OnBackPressedDispatcher;->c:Lc/m;

    .line 6
    .line 7
    invoke-virtual {v0}, Lp1/e;->a()V

    .line 8
    .line 9
    return-void
.end method